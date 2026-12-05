package cn.edu.nwpu.labassistant.agentchat;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

@Component
public class ChatRateLimiter {

    static final int LIMIT = 20;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm");

    private final StringRedisTemplate redis;

    public ChatRateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void consume(long userId) {
        String key = "chat:rate:" + userId + ":" + ZonedDateTime.now(SHANGHAI).format(MINUTE);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                throw new ChatProblems.ChatUnavailableException();
            }
            Long ttl = redis.getExpire(key, TimeUnit.SECONDS);
            if (ttl == null || ttl < 0) {
                redis.expire(key, Duration.ofSeconds(90));
            }
            if (count > LIMIT) {
                throw new ChatProblems.RateLimitedException();
            }
        } catch (ChatProblems.RateLimitedException | ChatProblems.ChatUnavailableException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new ChatProblems.ChatUnavailableException();
        }
    }
}
