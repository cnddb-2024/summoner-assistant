package com.summoner.chat.memory;

import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 短期记忆 Redis 仓储：官方 ChatMemoryRepository SPI 的薄实现（ADR 3.2）。
 *
 * <p>立项三问：2.0.1 官方仓储开箱 starter 仅 JDBC（本地 m2 构件清单实证）；
 * 2.1 改名 Session Memory 无新增 Redis 仓储；不用 JDBC 因基建统一在 Redis。
 * 代价：自担消息序列化与 TTL——本实现只持久化 USER/ASSISTANT 消息
 * （SYSTEM 提示词每请求动态组装，不入库；工具消息属循环中间态，不进记忆）。</p>
 *
 * <p>存储形态：Redis LIST sa:chat:memory:{conversationId}，每元素一条消息 JSON
 * {"type":"USER|ASSISTANT","content":"…"}。窗口淘汰不在本层（官方
 * MessageWindowChatMemory 负责），本层全量存取——saveAll 语义为整体替换。</p>
 */
@Component
public class RedisChatMemoryRepository implements ChatMemoryRepository {

    private static final String KEY_PREFIX = "sa:chat:memory:";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final StringRedisTemplate redis;

    public RedisChatMemoryRepository(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public List<String> findConversationIds() {
        Set<String> keys = redis.keys(KEY_PREFIX + "*");
        List<String> ids = new ArrayList<>();
        if (keys != null) {
            keys.forEach(k -> ids.add(k.substring(KEY_PREFIX.length())));
        }
        return ids;
    }

    @Override
    public List<Message> findByConversationId(String conversationId) {
        List<String> raw = redis.opsForList().range(KEY_PREFIX + conversationId, 0, -1);
        List<Message> messages = new ArrayList<>();
        if (raw == null) {
            return messages;
        }
        for (String json : raw) {
            JsonNode node = MAPPER.readTree(json);
            String content = node.path("content").asText();
            MessageType type = MessageType.valueOf(node.path("type").asText());
            if (type == MessageType.USER) {
                messages.add(new UserMessage(content));
            } else if (type == MessageType.ASSISTANT) {
                messages.add(new AssistantMessage(content));
            }
        }
        return messages;
    }

    @Override
    public void saveAll(String conversationId, List<Message> messages) {
        String key = KEY_PREFIX + conversationId;
        redis.delete(key);
        for (Message m : messages) {
            MessageType t = m.getMessageType();
            if (t != MessageType.USER && t != MessageType.ASSISTANT) {
                continue;
            }
            String content = m.getText() == null ? "" : m.getText();
            String json = MAPPER.writeValueAsString(
                    MAPPER.createObjectNode().put("type", t.name()).put("content", content));
            redis.opsForList().rightPush(key, json);
        }
    }

    @Override
    public void deleteByConversationId(String conversationId) {
        redis.delete(KEY_PREFIX + conversationId);
    }
}
