package com.college.elective.security;

import com.college.elective.common.RedisKeys;
import com.college.elective.config.ElectiveProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * JWT 令牌生成与解析工具。
 *
 * <p>除 JWT 自身签名校验外，令牌同时写入 Redis，支持服务端主动失效（退出登录、管理员禁用账号）。</p>
 */
@Slf4j
@Component
public class JwtTokenProvider {

    /**
     * 会话绝对到期时刻的声明名（epoch 毫秒）。
     *
     * <p>该声明只在签发时写入一次，续期时不会刷新，
     * 因此它是判断「会话是否已到期」的唯一权威依据。</p>
     */
    private static final String CLAIM_ABSOLUTE_EXPIRE = "absExp";

    private final ElectiveProperties properties;
    private final StringRedisTemplate stringRedisTemplate;

    private final SecretKey secretKey;
    //启动即失败：如果哪天有人误改了 elective.jwt.secret 配置，
    // 服务会立刻启动失败并告诉你原因，而不是等到生产环境第一个用户登录时才发现
    //（双重检测：登陆时有问题才爆发）
    public JwtTokenProvider(ElectiveProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties;
        this.stringRedisTemplate = redisTemplate;
        byte[] secretBytes = properties.getJwt().getSecret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < 32) {
            throw new IllegalStateException(
                "JWT 密钥长度不足 32 字节，当前为 " + secretBytes.length + " 字节，请在配置中调整 elective.jwt.secret");
        }
        this.secretKey = Keys.hmacShaKeyFor(secretBytes);
    }

    /**
     * 生成访问令牌。
     *
     * @param userId   用户ID
     * @param username 登录账号
     * @param role     角色标识（STUDENT/TEACHER/ADMIN）
     * @return JWT 字符串
     */
    public String generateToken(Long userId, String username, String role) {
        long expireSeconds = properties.getJwt().getExpireSeconds();
        Date now = new Date();
        Map<String, Object> claims = new HashMap<>(5);
        claims.put("uid", userId);
        claims.put("username", username);
        claims.put("role", role);
        // 会话绝对到期时刻（epoch 毫秒）：滑动续期不得越过该时间点
        claims.put(CLAIM_ABSOLUTE_EXPIRE, now.getTime() + properties.getJwt().getMaxSessionSeconds() * 1000);

        String token = Jwts.builder()
            .claims(claims)
            .subject(String.valueOf(userId))
            .issuer("college-elective-system")
            .issuedAt(now)
            .expiration(new Date(now.getTime() + expireSeconds * 1000))
            .signWith(secretKey)
            .compact();

        // 写入 Redis，作为令牌白名单，支持服务端主动注销
        stringRedisTemplate.opsForValue().set(
            RedisKeys.AUTH_TOKEN + userId, token, expireSeconds, TimeUnit.SECONDS);
        return token;
    }

    /**
     * 解析令牌。签名非法返回 null；已过期但签名正确仍返回声明，
     * 由 Redis 白名单决定是否继续有效（滑动会话）。
     */
    public Claims parseToken(String token) {
        try {
            return Jwts.parser()
                .verifyWith(secretKey)
                .requireIssuer("college-elective-system")
                .build()
                .parseSignedClaims(token)
                .getPayload();
        } catch (ExpiredJwtException e) {
            return e.getClaims();
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("JWT 解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 校验令牌是否仍在白名单内（未被注销）。
     */
    public boolean isTokenValid(Long userId, String token) {
        String cached = stringRedisTemplate.opsForValue().get(RedisKeys.AUTH_TOKEN + userId);
        return cached != null && cached.equals(token);
    }

    /**
     * 白名单剩余有效期低于阈值时续期。
     */
    public boolean shouldRefresh(Long userId) {
        Long ttl = stringRedisTemplate.getExpire(RedisKeys.AUTH_TOKEN + userId, TimeUnit.SECONDS);
        return ttl != null && ttl > 0 && ttl < properties.getJwt().getRefreshThresholdSeconds();
    }

    /**
     * 判断令牌声明剩余有效期是否低于续期阈值（兼容旧调用）。
     */
    public boolean shouldRefresh(Claims claims) {
        Date expiration = claims.getExpiration();
        if (expiration == null) {
            return false;
        }
        long remainingSeconds = (expiration.getTime() - System.currentTimeMillis()) / 1000;
        return remainingSeconds < properties.getJwt().getRefreshThresholdSeconds();
    }

    /**
     * 会话是否已超过绝对有效期。
     *
     * <p><b>这是滑动续期的刹车</b>：白名单有效只说明「令牌没被注销」，
     * 不代表「会话还该继续」。若不做绝对上限，只要客户端持续发请求，
     * 令牌可以被永久续期，泄露的令牌等同于永久通行证。</p>
     *
     * <p><b>为什么对历史令牌也能判定</b>：缺少 {@code absExp} 声明的旧令牌，
     * 按「签发时间 + 最大会话时长」推算，判定口径保持一致。</p>
     *
     * @param claims 令牌声明
     * @return {@code true} 表示会话已到期，必须重新登录
     */
    public boolean isSessionExpired(Claims claims) {
        if (claims == null) {
            return true;
        }
        long absoluteExpireAt = resolveAbsoluteExpireAt(claims);
        return absoluteExpireAt <= 0 || System.currentTimeMillis() >= absoluteExpireAt;
    }

    /**
     * 是否仍允许滑动续期（未超过绝对有效期）。
     *
     * @param claims 令牌声明
     * @return {@code true} 表示可以继续续期
     */
    public boolean canRefresh(Claims claims) {
        return !isSessionExpired(claims);
    }

    /**
     * 解析会话绝对到期时刻（epoch 毫秒）。
     */
    private long resolveAbsoluteExpireAt(Claims claims) {
        Object raw = claims.get(CLAIM_ABSOLUTE_EXPIRE);
        if (raw instanceof Number number) {
            return number.longValue();
        }
        // 兼容上线前签发的令牌：无 absExp 声明时按签发时间推算
        Date issuedAt = claims.getIssuedAt();
        if (issuedAt != null) {
            return issuedAt.getTime() + properties.getJwt().getMaxSessionSeconds() * 1000;
        }
        Date expiration = claims.getExpiration();
        return expiration == null ? 0L : expiration.getTime();
    }

    /**
     * 将令牌与用户扩展缓存的 Redis 有效期延长至配置值（滑动过期）。
     */
    public void refreshToken(Long userId, String token) {
        long expireSeconds = properties.getJwt().getExpireSeconds();
        stringRedisTemplate.opsForValue().set(
            RedisKeys.AUTH_TOKEN + userId, token, expireSeconds, TimeUnit.SECONDS);
        stringRedisTemplate.expire(RedisKeys.AUTH_USER + userId, expireSeconds, TimeUnit.SECONDS);
    }

    /**
     * 注销令牌：从白名单移除，并清理登录扩展缓存。
     */
    public void invalidateToken(Long userId) {
        stringRedisTemplate.delete(RedisKeys.AUTH_TOKEN + userId);
        stringRedisTemplate.delete(RedisKeys.AUTH_USER + userId);
    }

    /**
     * 提取请求头中的令牌（去除前缀）。
     *
     * <p>必须携带配置的 scheme 前缀（默认 {@code Bearer }）。此前在缺少前缀时
     * 会把整个请求头当作令牌返回，导致 {@code Authorization: <token>} 这种
     * 不符合 RFC 6750 的写法也能通过认证；服务端一旦「宽容」，
     * 客户端的错误实现就不会被发现，也会让网关/日志的鉴权规则形同虚设。</p>
     *
     * @param header {@code Authorization} 请求头
     * @return 去掉前缀的令牌；格式不符返回 {@code null}
     */
    public String resolveToken(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        String value = header.trim();
        String prefix = properties.getJwt().getPrefix();
        if (prefix == null || prefix.isBlank()) {
            return value;
        }
        if (!value.startsWith(prefix)) {
            return null;
        }
        String token = value.substring(prefix.length()).trim();
        return token.isEmpty() ? null : token;
    }

    public String getHeaderName() {
        return properties.getJwt().getHeader();
    }

    public long getExpireSeconds() {
        return properties.getJwt().getExpireSeconds();
    }
}
