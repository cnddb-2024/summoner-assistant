package com.summoner.mcp.tool;

import com.summoner.mcp.client.RiotClient;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * Riot 战绩工具集（MCP 发布，chat-service 战绩 Agent 消费）。
 *
 * <p>工具 description 是给模型看的"使用说明书"（A1 结论）：写清参数格式
 * （Riot ID 带 # 与大区 tag）与调用时机，模型才能正确编排
 * "account → summoner/league → match" 的多跳调用。</p>
 *
 * <p>返回人类可读中文文本（非裸 JSON）——模型消费友好，token 也省。</p>
 */
@Component
public class RiotTools {

    private final RiotClient riot;

    public RiotTools(RiotClient riot) {
        this.riot = riot;
    }

    @McpTool(description = "按 Riot ID 查询召唤师档案：等级、排位分段（单双排/灵活组排）、总胜率。参数格式：gameName 为玩家名（不含#），tagLine 为 # 后的大区代号（如 EUW、KR、#CN 不适用需用对应 tag）。调用前向用户确认完整 Riot ID（名#+tag）。")
    public String get_summoner_info(
            @McpToolParam(description = "Riot ID 游戏名部分，例如 Hide on bush（不含 #）", required = true)
            String gameName,
            @McpToolParam(description = "Riot ID 大区代号，例如 KR、EUW、NA1", required = true)
            String tagLine) {
        if (riot.keyMissing()) {
            return "Riot API key 未配置（环境变量 RIOT_API_KEY）：无法查询真实战绩，请先在 developer.riotgames.com 注册 dev key";
        }
        try {
            JsonNode account = riot.accountByRiotId(gameName, tagLine);
            String puuid = account.path("puuid").asText();
            String resolvedName = account.path("gameName").asText() + "#" + account.path("tagLine").asText();

            JsonNode summoner = riot.summonerByPuuid(puuid);
            long level = summoner.path("summonerLevel").asLong();

            JsonNode entries = riot.leagueEntriesByPuuid(puuid);
            StringBuilder sb = new StringBuilder();
            sb.append("召唤师 ").append(resolvedName)
              .append("（等级 ").append(level).append("）\n");
            if (entries != null && entries.isArray() && !entries.isEmpty()) {
                for (JsonNode e : entries) {
                    String queue = e.path("queueType").asText();
                    String tier = e.path("tier").asText() + " " + e.path("rank").asText()
                            + " " + e.path("leaguePoints").asInt() + " LP";
                    int wins = e.path("wins").asInt();
                    int losses = e.path("losses").asInt();
                    sb.append("· ").append(translateQueue(queue)).append("：")
                      .append(tier).append("（").append(wins).append("胜 ").append(losses)
                      .append("败，胜率 ").append(String.format("%.0f%%", 100.0 * wins / Math.max(1, wins + losses)))
                      .append("）\n");
                }
            } else {
                sb.append("· 本赛季暂无排位记录（未定级或未打）\n");
            }
            return sb.toString();
        } catch (RestClientException e) {
            return riot.describeError(e);
        }
    }

    @McpTool(description = "按 Riot ID 查询最近 N 场对局战绩：每场英雄、KDA、胜负、时长。先调用 get_summoner_info 或本工具确认召唤师存在。")
    public String get_match_history(
            @McpToolParam(description = "Riot ID 游戏名部分", required = true) String gameName,
            @McpToolParam(description = "Riot ID 大区代号，例如 KR、EUW", required = true) String tagLine,
            @McpToolParam(description = "查询场次，1-10，默认 5") Integer count) {
        if (riot.keyMissing()) {
            return "Riot API key 未配置（环境变量 RIOT_API_KEY）：无法查询真实战绩";
        }
        int n = count == null || count < 1 ? 5 : Math.min(count, 10);
        try {
            JsonNode account = riot.accountByRiotId(gameName, tagLine);
            String puuid = account.path("puuid").asText();
            List<String> matchIds = riot.recentMatchIds(puuid, n);
            if (matchIds.isEmpty()) {
                return "未找到证据：该召唤师最近没有对局记录";
            }
            StringBuilder sb = new StringBuilder();
            int wins = 0;
            for (String matchId : matchIds) {
                JsonNode match = riot.matchDetail(matchId);
                JsonNode info = match.path("info");
                long duration = info.path("gameDuration").asLong();
                JsonNode participants = info.path("participants");
                for (JsonNode p : participants) {
                    if (puuid.equals(p.path("puuid").asText())) {
                        boolean win = p.path("win").asBoolean();
                        if (win) wins++;
                        int k = p.path("kills").asInt();
                        int d = p.path("deaths").asInt();
                        int a = p.path("assists").asInt();
                        long mins = duration / 60;
                        sb.append("· ").append(p.path("championName").asText())
                          .append("：").append(k).append("/").append(d).append("/").append(a)
                          .append("，").append(win ? "胜" : "负")
                          .append("，时长 ").append(mins).append(" 分钟\n");
                        break;
                    }
                }
            }
            sb.insert(0, "最近 " + matchIds.size() + " 场（" + wins + " 胜 " + (matchIds.size() - wins) + " 负）：\n");
            return sb.toString();
        } catch (RestClientException e) {
            return riot.describeError(e);
        }
    }

    private String translateQueue(String queueType) {
        return switch (queueType) {
            case "RANKED_SOLO_5x5" -> "单双排";
            case "RANKED_FLEX_SR" -> "灵活组排";
            case "RANKED_TFT" -> "云顶之弈";
            default -> queueType;
        };
    }
}
