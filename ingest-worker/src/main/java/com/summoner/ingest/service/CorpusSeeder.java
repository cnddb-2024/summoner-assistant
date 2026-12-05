package com.summoner.ingest.service;

import com.summoner.ingest.config.RabbitMqConfig;
import com.summoner.ingest.model.IngestDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * 语料播种器：从 Data Dragon 拉英雄总表 + 装备总表，逐条发布入库消息。
 *
 * <p>两个 HTTP 请求拿到全量语料（约 170 英雄 blurb + 250 装备 plaintext），
 * 嵌入与入库全部走 MQ 异步——播种接口毫秒级返回，体现队列解耦价值。
 * 文案为官方 zh_CN（英雄 blurb / 装备 plaintext），即 RAG 知识库语料源
 * （spec 4.4 数据源策略第 3 层）。</p>
 */
@Service
public class CorpusSeeder {

    private static final Logger log = LoggerFactory.getLogger(CorpusSeeder.class);

    private final RabbitTemplate rabbit;
    private final RestClient ddragon;

    public CorpusSeeder(RabbitTemplate rabbit, RestClient.Builder builder) {
        this.rabbit = rabbit;
        this.ddragon = builder.baseUrl("https://ddragon.leagueoflegends.com").build();
    }

    public int publishCorpus() {
        JsonNode versions = ddragon.get().uri("/api/versions.json").retrieve().body(JsonNode.class);
        String version = versions != null && versions.isArray() && !versions.isEmpty()
                ? versions.get(0).asText() : "16.23.1";

        int count = 0;

        // 英雄：champion.json data map → 每英雄一条文档（名称+称号+简介+标签+属性）
        JsonNode champions = ddragon.get()
                .uri("/cdn/{version}/data/zh_CN/champion.json", version)
                .retrieve()
                .body(JsonNode.class);
        for (JsonNode c : champions.path("data")) {
            String content = "英雄【" + c.path("name").asText() + "】（英文 id " + c.path("id").asText()
                    + "）称号：" + c.path("title").asText() + "。"
                    + c.path("blurb").asText()
                    + " 定位标签：" + join(c.path("tags"))
                    + "。难度 " + c.path("info").path("difficulty").asInt()
                    + "，攻击 " + c.path("info").path("attack").asInt()
                    + "，法术 " + c.path("info").path("magic").asInt()
                    + "，防御 " + c.path("info").path("defense").asInt() + "。";
            publish(new IngestDocument("ddragon-champion-" + c.path("id").asText(),
                    "ddragon-champion", c.path("name").asText(), content));
            count++;
        }

        // 装备：item.json → 每装备一条（过滤无名/消耗品占位）
        JsonNode items = ddragon.get()
                .uri("/cdn/{version}/data/zh_CN/item.json", version)
                .retrieve()
                .body(JsonNode.class);
        for (JsonNode item : items.path("data")) {
            String name = item.path("name").asText();
            String plain = item.path("plaintext").asText();
            if (name.isBlank() || plain.isBlank()) {
                continue;
            }
            String content = "装备【" + name + "】售价 " + item.path("gold").path("total").asInt()
                    + " 金。效果：" + plain
                    + " 类别标签：" + join(item.path("tags")) + "。";
            publish(new IngestDocument("ddragon-item-" + item.path("id").asInt(),
                    "ddragon-item", name, content));
            count++;
        }

        log.info("语料播种完成：版本 {}，共发布 {} 条文档消息", version, count);
        return count;
    }

    private void publish(IngestDocument doc) {
        rabbit.convertAndSend(RabbitMqConfig.EXCHANGE, RabbitMqConfig.ROUTING_KEY, doc);
    }

    private String join(JsonNode tags) {
        StringBuilder sb = new StringBuilder();
        tags.forEach(t -> {
            if (!sb.isEmpty()) {
                sb.append('/');
            }
            sb.append(t.asText());
        });
        return sb.toString();
    }
}
