package cn.edu.nwpu.labassistant.auth;

import cn.edu.nwpu.labassistant.infrastructure.mapper.UserMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;

@Service
public class AuthService {

    static final Duration SESSION_TTL = Duration.ofHours(8);
    private static final String SESSION_PREFIX = "session:";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserMapper userMapper;
    private final StringRedisTemplate redis;

    public AuthService(UserMapper userMapper, StringRedisTemplate redis) {
        this.userMapper = userMapper;
        this.redis = redis;
    }

    public LoginResponse login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            return null;
        }
        UserAccount user = userMapper.findByUsername(username.trim());
        if (user == null || !passwordMatches(password, user.getPasswordHash())) {
            return null;
        }
        String token = newToken();
        redis.opsForValue().set(sessionKey(token), Long.toString(user.getId()), SESSION_TTL);
        return new LoginResponse(token, user.getUsername(), user.getRole(), user.getTrainingStatus());
    }

    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        redis.delete(sessionKey(token));
    }

    public CurrentUser resolve(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String userId = redis.opsForValue().get(sessionKey(token));
        if (userId == null || userId.isBlank()) {
            return null;
        }
        long id;
        try {
            id = Long.parseLong(userId);
        } catch (NumberFormatException ex) {
            return null;
        }
        UserAccount user = userMapper.findById(id);
        return user == null ? null : user.toCurrentUser();
    }

    private static boolean passwordMatches(String password, String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank()) {
            return false;
        }
        try {
            return BCrypt.checkpw(password, passwordHash);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static String sessionKey(String token) {
        return SESSION_PREFIX + token;
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
