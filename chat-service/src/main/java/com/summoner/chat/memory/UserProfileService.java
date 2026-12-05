package com.summoner.chat.memory;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * 长期记忆：Redis 用户偏好画像（跨会话，spec 4.3）。
 *
 * <p>存储：Redis HASH sa:chat:profile:{userId}（常问英雄/段位/主打位置/备注）。
 * 更新：回答完成后一次轻量 LLM 结构化输出抽取（.entity(ProfilePatch)，
 * 只取非空字段合并——单次调用成本可控，可配置关闭）。</p>
 *
 * <p>注入：每次提问前读画像拼进 system prompt（对齐 Redis 官方参照项目
 * "双 Advisor 记忆增强"思路——本项目用显式注入替代第二个 Advisor，语义相同）。</p>
 */
@Service
public class UserProfileService {

    private static final Logger log = LoggerFactory.getLogger(UserProfileService.class);
    private static final String KEY_PREFIX = "sa:chat:profile:";

    /** 画像字段（与 HASH field 一一对应） */
    private static final String[] FIELDS = {"favoriteChampions", "rank", "preferredRole", "notes"};

    private final StringRedisTemplate redis;
    private final ChatClient extractor;
    private final boolean extractionEnabled;

    public UserProfileService(StringRedisTemplate redis,
                              ChatClient.Builder builder,
                              @Value("${app.memory.profile-extraction:true}") boolean extractionEnabled) {
        this.redis = redis;
        this.extractionEnabled = extractionEnabled;
        this.extractor = builder.build();
    }

    /** 读画像（拼 system prompt 用；空画像返回空串——prompt 块由调用方拼接） */
    public String loadProfileBlock(String userId) {
        Map<Object, Object> entries = redis.opsForHash().entries(KEY_PREFIX + userId);
        if (entries.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("【用户画像（长期记忆，跨会话有效）】\n");
        if (notBlank(entries.get("favoriteChampions"))) {
            sb.append("· 常问英雄：").append(entries.get("favoriteChampions")).append("\n");
        }
        if (notBlank(entries.get("rank"))) {
            sb.append("· 段位：").append(entries.get("rank")).append("\n");
        }
        if (notBlank(entries.get("preferredRole"))) {
            sb.append("· 主打位置：").append(entries.get("preferredRole")).append("\n");
        }
        if (notBlank(entries.get("notes"))) {
            sb.append("· 其他偏好：").append(entries.get("notes")).append("\n");
        }
        return sb.toString();
    }

    /** 回答完成后抽取画像（异步执行不阻塞 SSE 收尾；失败静默记日志） */
    public void extractAsync(String userId, String userMessage, String assistantAnswer) {
        if (!extractionEnabled || userId == null || userId.isBlank()) {
            return;
        }
        String prompt = """
                从下面这轮客服对话中抽取用户的长期偏好信息（没有的字段输出 null，禁止编造）：
                - favoriteChampions：用户提到自己常玩/在玩的英雄
                - rank：用户提到的段位
                - preferredRole：用户主打位置（上/打野/中/下/辅助）
                - notes：其他有价值的长期偏好（一句话）

                用户消息：%s
                助手回答：%s
                """.formatted(truncate(userMessage, 500), truncate(assistantAnswer, 800));
        try {
            ProfilePatch patch = extractor.prompt()
                    .user(prompt)
                    .call()
                    .entity(ProfilePatch.class);
            String key = KEY_PREFIX + userId;
            if (patch != null) {
                if (notBlank(patch.favoriteChampions())) {
                    redis.opsForHash().put(key, "favoriteChampions", patch.favoriteChampions());
                }
                if (notBlank(patch.rank())) {
                    redis.opsForHash().put(key, "rank", patch.rank());
                }
                if (notBlank(patch.preferredRole())) {
                    redis.opsForHash().put(key, "preferredRole", patch.preferredRole());
                }
                if (notBlank(patch.notes())) {
                    redis.opsForHash().put(key, "notes", patch.notes());
                }
            }
        } catch (Exception e) {
            log.warn("画像抽取失败（不影响主链路）：userId={}", userId, e);
        }
    }

    private boolean notBlank(Object v) {
        return v != null && !v.toString().isBlank();
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /** 结构化抽取结果（null 字段不覆盖既有画像） */
    record ProfilePatch(String favoriteChampions, String rank, String preferredRole, String notes) {
    }
}
