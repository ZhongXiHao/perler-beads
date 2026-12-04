package com.cshlands.perler_beads.api.common.cache;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;

@Configuration
public class CacheConfig {
    /**
     * 缓存用的 RedisTemplate：key 是字符串，value 原样存字节，编解码由 {@link CacheCodec} 负责。
     * <p>
     * value 的序列化器必须明确设成 {@code RedisSerializer.byteArray()}：不设（或者设成还没初始化的
     * {@code getDefaultSerializer()}，这时是 null）的话，afterPropertiesSet 会补上 JDK 序列化，
     * Redis 里存的是 {@code aced0005...} 开头的 Java 序列化数据：多 27 个字节的头、redis-cli 里看不到 JSON，
     * 读的时候还要做 JDK 反序列化（反序列化漏洞的常见来源）。
     * <p>
     * bean 名不能叫 redisTemplate：Spring Boot 自动配置的那个带 {@code @ConditionalOnMissingBean(name = "redisTemplate")}，
     * 同名会让它不再创建。注入时写 {@code RedisTemplate<String, byte[]>}，按泛型匹配到这一个。
     */
    @Bean
    RedisTemplate<String, byte[]> cacheRedisTemplate(RedisConnectionFactory factory) {
        RedisTemplate<String, byte[]> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(RedisSerializer.string());
        template.setValueSerializer(RedisSerializer.byteArray());
        // 不用 Hash；也设上，免得以后误用时悄悄变成 JDK 序列化
        template.setHashKeySerializer(RedisSerializer.string());
        template.setHashValueSerializer(RedisSerializer.byteArray());
        // 关掉默认的 JDK 序列化：漏设哪个序列化器时直接报错，而不是悄悄用它
        template.setEnableDefaultSerializer(false);
        return template;   // afterPropertiesSet 由 Spring 在创建 bean 后调用（RedisTemplate 实现了 InitializingBean）
    }
}
