package com.college.elective.config;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.jsontype.impl.LaissezFaireSubTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Redis 配置：序列化方式与原子脚本。
 *
 * <p>Redis 在系统中承担三类职责：令牌白名单、登录失败计数、抽签单写者锁
 * （按令牌释放，保证只释放自己的锁）。对应脚本：</p>
 * <ul>
 *   <li>{@code record_login_fail.lua}：登录失败计数累加、TTL 设置与索引登记；</li>
 *   <li>{@code release_lock.lua}：校验令牌后删除锁。</li>
 * </ul>
 */
@Configuration
public class RedisConfig {

    /**
     * 通用 RedisTemplate：key 使用 String 序列化，value 使用 JSON 序列化（保留类型信息）。
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.ANY);
        mapper.activateDefaultTyping(LaissezFaireSubTypeValidator.instance,
                ObjectMapper.DefaultTyping.NON_FINAL, JsonTypeInfo.As.PROPERTY);

        GenericJackson2JsonRedisSerializer jsonSerializer = new GenericJackson2JsonRedisSerializer(mapper);
        StringRedisSerializer stringSerializer = new StringRedisSerializer();

        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);
        template.afterPropertiesSet();
        return template;
    }

    /**
     * 登录失败计数原子脚本：计数累加并设置首次失败的过期时间。
     *
     * <p>将 INCR 与 EXPIRE 合并为一次原子执行，避免两条命令之间出现异常
     * 导致 Key 未设置 TTL、账号被永久锁定。</p>
     */
    @Bean
    public DefaultRedisScript<Long> recordLoginFailScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/record_login_fail.lua"));
        script.setResultType(Long.class);
        return script;
    }

    /**
     * 按令牌释放分布式锁：避免误删后来者持有的锁。
     *
     * <p>抽签执行时的单写者锁（{@code elective:lottery:draw:lock:*}）复用它。</p>
     */
    @Bean
    public DefaultRedisScript<Long> releaseLockScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("lua/release_lock.lua"));
        script.setResultType(Long.class);
        return script;
    }

    /**
     * Lua 脚本依赖 StringRedisTemplate 执行以保证序列化一致性。
     */
    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }
}
