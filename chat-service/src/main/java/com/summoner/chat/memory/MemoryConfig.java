package com.summoner.chat.memory;

import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 短期记忆组装（ADR 3.2）：自研 Redis 仓储 + 官方窗口淘汰内核。
 *
 * <p>窗口策略：maxMessages=20（10 轮问答）；淘汰逻辑全部交给官方
 * MessageWindowChatMemory，不自研。挂载形态：MessageChatMemoryAdvisor.builder(...).build()
 * （advisors.md 2.0 官方写法），conversationId 由请求期
 * {@code .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, id))} 传入。</p>
 */
@Configuration
public class MemoryConfig {

    @Bean
    public ChatMemory chatMemory(RedisChatMemoryRepository repository,
                                 @Value("${app.memory.max-messages:20}") int maxMessages) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(maxMessages)
                .build();
    }

    @Bean
    public MessageChatMemoryAdvisor messageChatMemoryAdvisor(ChatMemory chatMemory) {
        return MessageChatMemoryAdvisor.builder(chatMemory).build();
    }
}
