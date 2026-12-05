package com.summoner.chat.intent;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

/**
 * 意图分类器（Supervisor 的路由决策，spec 4.2）。
 *
 * <p>实现口径（ADR 3.3）：LLM 结构化输出直接产出路由决策（.entity(RouteDecision)），
 * 不引 graph 生态——一跳分类 + 单 Agent 作答，无多轮循环需求。</p>
 *
 * <p>rewritten 字段：消解指代后的自包含问题（"刚才那个英雄怎么出装" →
 * "剑圣怎么出装"），供下游 Agent 作为提问输入——这同时是 Agentic RAG
 * 检索查询质量的兜底。</p>
 */
@Service
public class IntentClassifier {

    private static final String CLASSIFY_PROMPT = """
            你是智能客服的意图路由器。将用户消息分类到且仅分类到一个领域：

            1. MATCH_HISTORY：查询召唤师信息、排位分段、对局战绩（需要 Riot API）
            2. CHAMPION_GUIDE：英雄攻略、玩法思路、出装思路、对线技巧、打野路线等泛攻略问题
            3. ITEMS_RUNES：具体装备的属性/价格/效果、具体符文的名字/效果/搭配（指向明确的具体装备或符文体系）
            4. CHITCHAT：问候、闲聊、与游戏无关、或以上都不明确的问题

            边界规则：
            - "XX 怎么出装/怎么玩/带什么符文思路" → CHAMPION_GUIDE（是思路咨询）
            - "无尽之刃什么效果/掠食者符文是什么" → ITEMS_RUNES（是具体数据查询）
            - 同时涉及战绩与攻略时，以用户的主要目的为准
            - 消息含"我/我的"且提到段位战绩 → MATCH_HISTORY

            rewritten 字段：把用户消息改写为消解了指代的自包含问题（多轮对话里的
            "他/那个/刚才说的"要替换为具体对象；已是自包含则原样输出）。
            """;

    private final ChatClient classifier;

    public IntentClassifier(ChatClient.Builder builder) {
        this.classifier = builder.build();
    }

    public RouteDecision classify(String userMessage) {
        RouteDecision decision = classifier.prompt()
                .system(CLASSIFY_PROMPT)
                .user(userMessage)
                .call()
                .entity(RouteDecision.class);
        if (decision == null || decision.route() == null) {
            return new RouteDecision(Route.CHITCHAT, userMessage);
        }
        String rewritten = decision.rewritten() == null || decision.rewritten().isBlank()
                ? userMessage : decision.rewritten();
        return new RouteDecision(decision.route(), rewritten);
    }

    /** 路由枚举（领域 Agent 一一对应） */
    public enum Route {
        MATCH_HISTORY, CHAMPION_GUIDE, ITEMS_RUNES, CHITCHAT
    }

    /** 路由决策：route 意图 + rewritten 消解指代后的自包含问题 */
    public record RouteDecision(Route route, String rewritten) {
    }
}
