package com.summoner.mcp.tool;

import com.summoner.mcp.client.DDragonClient;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 装备/符文顾问工具集（Data Dragon 静态数据，免 key 稳定 CDN）。
 *
 * <p>装备符文 Agent 的数据源。英雄名支持中文（阿狸）或英文 id（Ahri），
 * 工具内部做名称→id 解析，失败返回"未找到证据"信号（A10 收敛纪律）。</p>
 */
@Component
public class DDragonTools {

    private final DDragonClient ddragon;

    public DDragonTools(DDragonClient ddragon) {
        this.ddragon = ddragon;
    }

    @McpTool(description = "查询英雄详情：定位/属性/技能与被动说明。支持中文英雄名（阿狸）或英文 id（Ahri）。回答英雄强度、技能机制类问题时使用。")
    public String get_champion_detail(
            @McpToolParam(description = "英雄名（中文如 阿狸，或英文 id 如 Ahri）", required = true)
            String championName) {
        try {
            String id = resolveChampionId(championName);
            if (id == null) {
                return "未找到证据：英雄数据中没有「" + championName + "」，请核对英雄名（建议用官方译名）";
            }
            JsonNode detail = ddragon.championDetail(id);
            JsonNode champ = detail.path("data").path(id);
            StringBuilder sb = new StringBuilder();
            sb.append("英雄 ").append(champ.path("name").asText())
              .append("（").append(champ.path("title").asText()).append("）\n")
              .append("定位标签：").append(joinTags(champ.path("tags"))).append("\n")
              .append("难度 ").append(champ.path("info").path("difficulty").asInt())
              .append(" / 攻击 ").append(champ.path("info").path("attack").asInt())
              .append(" / 法术 ").append(champ.path("info").path("magic").asInt())
              .append(" / 防御 ").append(champ.path("info").path("defense").asInt()).append("\n")
              .append("简介：").append(champ.path("blurb").asText()).append("\n");
            JsonNode passive = champ.path("passive");
            sb.append("被动【").append(passive.path("name").asText()).append("】")
              .append(strip(passive.path("description").asText())).append("\n");
            for (JsonNode spell : champ.path("spells")) {
                sb.append(spell.path("id").asText()).append("【").append(spell.path("name").asText())
                  .append("】").append(strip(spell.path("description").asText())).append("\n");
            }
            return sb.toString();
        } catch (RestClientException e) {
            return "Data Dragon 数据源不可达：" + e.getMessage() + "（检查外网连通性）";
        }
    }

    @McpTool(description = "查询装备列表与说明：可按名称过滤单个装备，或不带名称返回全部装备名清单。回答出装、装备效果类问题时使用。")
    public String get_items(
            @McpToolParam(description = "装备名过滤（中文，如 无尽之刃），留空返回全部装备名清单") String itemName) {
        try {
            JsonNode items = ddragon.items().path("data");
            if (itemName != null && !itemName.isBlank()) {
                for (JsonNode item : items) {
                    if (itemName.trim().equals(item.path("name").asText())) {
                        return "装备【" + item.path("name").asText() + "】\n"
                                + "售价 " + item.path("gold").path("total").asInt() + " 金\n"
                                + strip(item.path("description").asText());
                    }
                }
                return "未找到证据：装备列表中没有「" + itemName + "」，请核对官方译名";
            }
            List<String> names = new ArrayList<>();
            for (JsonNode item : items) {
                names.add(item.path("name").asText());
            }
            return "当前版本装备共 " + names.size() + " 件：" + String.join("、", names);
        } catch (RestClientException e) {
            return "Data Dragon 数据源不可达：" + e.getMessage();
        }
    }

    @McpTool(description = "查询符文体系：各系（精密/主宰/巫术/坚决/启迪）的基石与次级符文名称及简述。回答符文搭配类问题时使用。")
    public String get_runes(
            @McpToolParam(description = "符文系名过滤（如 精密、主宰），留空返回全部体系概览") String treeName) {
        try {
            JsonNode trees = ddragon.runes();
            StringBuilder sb = new StringBuilder();
            boolean filtered = false;
            for (JsonNode tree : trees) {
                String name = tree.path("name").asText();
                if (treeName != null && !treeName.isBlank() && !treeName.trim().equals(name)) {
                    continue;
                }
                filtered = true;
                sb.append("■ ").append(name).append(" 系\n");
                JsonNode slots = tree.path("slots");
                for (int i = 0; i < slots.size(); i++) {
                    List<String> runeNames = new ArrayList<>();
                    for (JsonNode rune : slots.get(i).path("runes")) {
                        runeNames.add(rune.path("name").asText());
                    }
                    sb.append(i == 0 ? "  基石：" : "  第" + i + "行：")
                      .append(String.join(" / ", runeNames)).append("\n");
                }
            }
            return filtered ? sb.toString()
                    : "未找到证据：符文体系中没有「" + treeName + "」，可选：" +
                      "精密/主宰/巫术/坚决/启迪";
        } catch (RestClientException e) {
            return "Data Dragon 数据源不可达：" + e.getMessage();
        }
    }

    /** 英雄名→id 解析：支持中文译名与英文 id 双向（大小写不敏感） */
    public String resolveChampionId(String name) {
        String needle = name == null ? "" : name.trim();
        if (needle.isEmpty()) {
            return null;
        }
        JsonNode champs = ddragon.champions().path("data");
        Map<String, String> byName = new LinkedHashMap<>();
        for (JsonNode c : champs) {
            byName.put(c.path("id").asText().toLowerCase(), c.path("id").asText());
            byName.put(c.path("name").asText().toLowerCase(), c.path("id").asText());
        }
        return byName.get(needle.toLowerCase());
    }

    private String joinTags(JsonNode tags) {
        List<String> list = new ArrayList<>();
        tags.forEach(t -> list.add(t.asText()));
        return String.join("、", list);
    }

    /** 去 HTML 标签（DDragon 描述内嵌 <span>/<br> 等） */
    private String strip(String html) {
        return html == null ? "" : html.replaceAll("<[^>]+>", "").replaceAll("\\s{2,}", " ").trim();
    }
}
