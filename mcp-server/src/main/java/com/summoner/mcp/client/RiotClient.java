package com.summoner.mcp.client;

import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.List;

/**
 * Riot 官方 API 客户端（HTTP 直连，dev key 走 X-Riot-Token 头）。
 *
 * <p>Riot 路由两级：platform（euw1/kr1/na1…，账号与排位）与 regional
 * （europe/asia/americas…，Account v1 与 Match v5 跨服路由）。
 * 端点实测口径（developer.riotgames.com）：
 * <ul>
 *   <li>Account by riot-id：GET {regional}/riot/account/v1/accounts/by-riot-id/{gameName}/{tagLine}</li>
 *   <li>Summoner by puuid：GET {platform}/lol/summoner/v4/summoners/by-puuid/{puuid}</li>
 *   <li>League by puuid：GET {platform}/lol/league/v4/entries/by-puuid/{puuid}</li>
 *   <li>Match ids：GET {regional}/lol/match/v5/matches/by-puuid/{puuid}/ids?start=0&count=n</li>
 *   <li>Match detail：GET {regional}/lol/match/v5/matches/{matchId}</li>
 * </ul></p>
 *
 * <p>降级纪律（architecture.md §6）：任何失败（401 key 过期 / 403 / 429 限流 / 网络不可达）
 * 返回结构化错误文本而非抛异常——模型拿到的是"可据此致歉收敛"的信号，不是栈溢出。</p>
 */
@Service
public class RiotClient {

    private final RestClient regionalClient;
    private final RestClient platformClient;
    private final boolean keyPresent;

    public RiotClient(
            @Value("${riot.regional-base-url:https://europe.api.riotgames.com}") String regionalBaseUrl,
            @Value("${riot.platform-base-url:https://euw1.api.riotgames.com}") String platformBaseUrl,
            @Value("${riot.api-key:}") String apiKey,
            RestClient.Builder builder) {
        this.keyPresent = apiKey != null && !apiKey.isBlank();
        this.regionalClient = builder
                .baseUrl(regionalBaseUrl)
                .defaultHeader("X-Riot-Token", apiKey)
                .build();
        this.platformClient = builder
                .baseUrl(platformBaseUrl)
                .defaultHeader("X-Riot-Token", apiKey)
                .build();
    }

    /** 按 Riot ID（gameName#tagLine）取账号：返回 puuid，供 summoner/match 接口续用 */
    public JsonNode accountByRiotId(String gameName, String tagLine) {
        return regionalClient.get()
                .uri("/riot/account/v1/accounts/by-riot-id/{gameName}/{tagLine}", gameName, tagLine)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 按 puuid 取召唤师档案（等级/头像等） */
    public JsonNode summonerByPuuid(String puuid) {
        return platformClient.get()
                .uri("/lol/summoner/v4/summoners/by-puuid/{puuid}", puuid)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 按 puuid 取排位分段（各队列 tier/rank/lp/胜败场） */
    public JsonNode leagueEntriesByPuuid(String puuid) {
        return platformClient.get()
                .uri("/lol/league/v4/entries/by-puuid/{puuid}", puuid)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 按 puuid 取最近对局 ID 列表 */
    public List<String> recentMatchIds(String puuid, int count) {
        JsonNode ids = regionalClient.get()
                .uri("/lol/match/v5/matches/by-puuid/{puuid}/ids?start=0&count={count}", puuid, count)
                .retrieve()
                .body(JsonNode.class);
        List<String> list = new ArrayList<>();
        if (ids != null && ids.isArray()) {
            ids.forEach(n -> list.add(n.asText()));
        }
        return list;
    }

    /** 取单局详情（participants 内含英雄/KDA/胜负/时长） */
    public JsonNode matchDetail(String matchId) {
        return regionalClient.get()
                .uri("/lol/match/v5/matches/{matchId}", matchId)
                .retrieve()
                .body(JsonNode.class);
    }

    /** 把 RestClient 异常翻译成"模型可收敛"的错误信号文本；key 缺失直接明示 */
    public boolean keyMissing() {
        return !keyPresent;
    }

    public String describeError(RestClientException e) {
        String msg = e.getMessage() == null ? "未知错误" : e.getMessage();
        if (msg.contains("401") || msg.contains("403")) {
            return "Riot API 鉴权失败（401/403）：dev key 可能已过期（24 小时有效期），请续签后重试";
        }
        if (msg.contains("429")) {
            return "Riot API 限流（429）：dev key 每秒 20 次/每 2 小时 100 次配额，请稍后再试";
        }
        if (msg.contains("404")) {
            return "未找到证据：Riot API 没有该召唤师/对局记录（请核对 Riot ID 与 tag 大区是否正确）";
        }
        return "Riot API 调用失败：" + msg + "（网络不可达时请检查代理配置）";
    }
}
