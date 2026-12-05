package com.summoner.chat.agent;

import com.summoner.chat.intent.IntentClassifier;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 领域 Agent 注册表（Supervisor 的被委派方，spec 4.2）。
 *
 * <p>每个 Agent = 专属 system prompt + 工具名单（MCP 工具名子集）。
 * 工具回调**每请求惰性解析**：MCP client initialized=false 时启动不依赖
 * mcp-server 存活，首次调用才握手 tools/list（A2 jar 实证）——注册表启动期
 * 只存名字不固化回调，mcp-server 晚启动也能在首个请求时自动接上。</p>
 */
@Component
public class AgentRegistry {

    private final ChatClient.Builder builder;
    private final ToolCallbackProvider toolCallbackProvider;
    private final Map<IntentClassifier.Route, DomainAgent> agents = new EnumMap<>(IntentClassifier.Route.class);

    public AgentRegistry(ChatClient.Builder builder, ToolCallbackProvider toolCallbackProvider) {
        this.builder = builder;
        this.toolCallbackProvider = toolCallbackProvider;
        registerAgents();
    }

    private void registerAgents() {
        agents.put(IntentClassifier.Route.MATCH_HISTORY, new DomainAgent(
                IntentClassifier.Route.MATCH_HISTORY,
                """
                你是 LOL 智能客服的战绩查询助手。使用提供的工具查询真实数据：
                - 先向用户确认完整 Riot ID（名#+大区 tag，如 Hide on bush#KR）——用户消息中没有就直接问，不要猜
                - get_summoner_info 查档案与分段；get_match_history 查最近对局
                - 用中文口语化总结数据（胜率、KDA 趋势），不要原样粘贴工具返回文本
                - 工具返回"未找到证据"或鉴权失败时如实告知原因并给出建议
                """,
                List.of("get_summoner_info", "get_match_history")));

        agents.put(IntentClassifier.Route.CHAMPION_GUIDE, new DomainAgent(
                IntentClassifier.Route.CHAMPION_GUIDE,
                """
                你是 LOL 智能客服的英雄攻略助手。回答攻略/玩法/出装思路类问题：
                - 优先调用 search_knowledge_base 检索知识库，查询词用自包含的检索问题
                - 首轮检索结果不足以回答时，换角度改写查询再检索（最多 2 次补充检索）
                - 检索结果充分后整合作答，并标注引用来源（片段的 title）
                - 知识库没有相关内容时声明"知识库暂无该内容"，再基于你的知识谨慎回答
                """,
                List.of("search_knowledge_base")));

        agents.put(IntentClassifier.Route.ITEMS_RUNES, new DomainAgent(
                IntentClassifier.Route.ITEMS_RUNES,
                """
                你是 LOL 智能客服的装备符文顾问。回答具体装备/符文数据查询：
                - get_champion_detail 查英雄定位与技能；get_items 查装备（可先要清单再单查）
                - get_runes 查符文体系（基石/次级行）
                - 引用具体数值时以工具返回为准，不确定就说明
                """,
                List.of("get_champion_detail", "get_items", "get_runes")));

        agents.put(IntentClassifier.Route.CHITCHAT, new DomainAgent(
                IntentClassifier.Route.CHITCHAT,
                """
                你是 LOL 智能客服的通用对话助手：语气友好简洁，主动把闲聊引导到
                能帮上忙的领域（战绩查询/英雄攻略/装备符文），一次最多给 2 个建议方向。
                """,
                List.of()));
    }

    /** 按名单解析 MCP 工具回调（每请求调用，容忍 mcp-server 晚启动） */
    public List<ToolCallback> resolveTools(DomainAgent agent) {
        if (agent.toolNames().isEmpty()) {
            return List.of();
        }
        Map<String, ToolCallback> pool = new java.util.HashMap<>();
        for (ToolCallback cb : toolCallbackProvider.getToolCallbacks()) {
            pool.put(cb.getToolDefinition().name(), cb);
        }
        List<ToolCallback> resolved = new ArrayList<>();
        for (String name : agent.toolNames()) {
            ToolCallback cb = pool.get(name);
            if (cb != null) {
                resolved.add(cb);
            }
        }
        return resolved;
    }

    public DomainAgent route(IntentClassifier.Route route) {
        return agents.getOrDefault(route, agents.get(IntentClassifier.Route.CHITCHAT));
    }

    public ChatClient.Builder builder() {
        return builder;
    }

    /** 领域 Agent：路由枚举 + system prompt + MCP 工具名单（回调请求期解析） */
    public record DomainAgent(IntentClassifier.Route route, String systemPrompt, List<String> toolNames) {
    }
}
