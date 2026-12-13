package com.cshlands.perler_beads.api.shop;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * ShopGeo 在 Redis 或 MySQL 出错时的行为，不连真实的库。
 */
class ShopGeoFailureTest {

    private final StringRedisTemplate redis = mock();
    private final ShopMapper shopMapper = mock();
    private final ShopGeo shopGeo = new ShopGeo(redis, shopMapper);

    @BeforeEach
    void redisIsDown() {
        when(redis.opsForGeo()).thenThrow(new RedisConnectionFailureException("测试：Redis 连不上"));
    }

    @Test
    void startupDoesNotFailWhenRedisIsDown() {
        when(shopMapper.selectAllLocations()).thenReturn(List.of(new ShopLocationRow(1L, 10, 20)));

        // ApplicationRunner 抛异常会让整个应用启动失败
        assertThatCode(() -> shopGeo.run(null)).doesNotThrowAnyException();
        verify(redis).opsForGeo();
    }

    @Test
    void startupDoesNotFailOrClearRedisWhenQueryFails() {
        when(shopMapper.selectAllLocations()).thenThrow(new QueryTimeoutException("测试：查库超时"));

        assertThatCode(() -> shopGeo.run(null)).doesNotThrowAnyException();
        // 查库失败时保留 Redis 里的旧数据，不能先删
        verify(redis, never()).delete(anyString());
    }

    @Test
    void startupWritesNothingWhenThereAreNoShops() {
        when(shopMapper.selectAllLocations()).thenReturn(List.of());

        shopGeo.run(null);

        // 空的 GEOADD 会报错
        verify(redis, never()).opsForGeo();
    }

    @Test
    void updateDoesNotFailWhenRedisIsDown() {
        assertThatCode(() -> shopGeo.update(1, 10, 20)).doesNotThrowAnyException();
        verify(redis).opsForGeo();
    }

    @Test
    void searchFailsWhenRedisIsDown() {
        // 不能返回空列表：用户会以为附近真的没有店
        assertThatThrownBy(() -> shopGeo.search(10, 20, 5000)).isInstanceOf(RedisConnectionFailureException.class);
    }
}
