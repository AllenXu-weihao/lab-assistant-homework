package cn.edu.nwpu.labassistant.agentchat;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

@Component
public class ChatSessionStore {

    private static final Duration TTL = Duration.ofMinutes(30);

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public ChatSessionStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public ChatMemory load(long userId, String sessionId) {
        String key = key(userId, sessionId);
        String json;
        try {
            json = redis.opsForValue().get(key);
        } catch (RuntimeException ex) {
            throw new ChatProblems.ChatUnavailableException();
        }
        if (json == null || json.isBlank()) {
            return new ChatMemory();
        }
        try {
            redis.expire(key, TTL);
        } catch (RuntimeException ex) {
            throw new ChatProblems.ChatUnavailableException();
        }
        try {
            ChatMemory memory = jsonMapper.readValue(json, ChatMemory.class);
            return memory == null ? new ChatMemory() : memory;
        } catch (RuntimeException ex) {
            return new ChatMemory();
        }
    }

    public void save(long userId, String sessionId, ChatMemory memory) {
        try {
            redis.opsForValue().set(key(userId, sessionId), jsonMapper.writeValueAsString(memory), TTL);
        } catch (RuntimeException ex) {
            throw new ChatProblems.ChatUnavailableException();
        }
    }

    private static String key(long userId, String sessionId) {
        return "chat:session:" + userId + ":" + sessionId;
    }
}
