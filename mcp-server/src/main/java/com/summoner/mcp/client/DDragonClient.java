package com.summoner.mcp.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Data Dragon 官方 CDN 客户端（免 key，静态版本化数据）。
 *
 * <p>版本号动态取 /api/versions.json 首元素（最新版本，2026-12-05 实测 16.23.1），
 * 进程内缓存避免每请求回源。locale 默认 zh_CN——返回中文文案，模型直接消费。</p>
 */
@Service
public class DDragonClient {

    private final RestClient client;
    private final String locale;
    private final AtomicReference<String> cachedVersion = new AtomicReference<>();

    public DDragonClient(@Value("${ddragon.locale:zh_CN}") String locale,
                         RestClient.Builder builder) {
        this.locale = locale;
        this.client = builder
                .baseUrl("https://ddragon.leagueoflegends.com")
                .build();
    }

    /** 当前版本号（首次调用拉取并缓存） */
    public String version() {
        String v = cachedVersion.get();
        if (v == null) {
            JsonNode versions = client.get()
                    .uri("/api/versions.json")
                    .retrieve()
                    .body(JsonNode.class);
            v = versions != null && versions.isArray() && !versions.isEmpty()
                    ? versions.get(0).asText() : "16.23.1";
            cachedVersion.set(v);
        }
        return v;
    }

    /** 英雄总表：data map（key=英文 id，value=name/title/blurb/info/tags） */
    public JsonNode champions() {
        return client.get()
                .uri("/cdn/{version}/data/{locale}/champion.json", version(), locale)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 单英雄详情：stats/spells/passive 完整数据 */
    public JsonNode championDetail(String championId) {
        return client.get()
                .uri("/cdn/{version}/data/{locale}/champion/{id}.json", version(), locale, championId)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 装备总表：data map（name/plaintext/gold/tags） */
    public JsonNode items() {
        return client.get()
                .uri("/cdn/{version}/data/{locale}/item.json", version(), locale)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 符文体系：各系 slots 与 runes（name/shortDesc） */
    public JsonNode runes() {
        return client.get()
                .uri("/cdn/{version}/data/{locale}/runesReforged.json", version(), locale)
                .retrieve()
                .body(JsonNode.class);
    }
}
