package com.cshlands.perler_beads.api.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * ShopGeo 写入 shop:geo：启动时全部写入、更新一家店。Redis 或 MySQL 出错的情况见 {@link ShopGeoFailureTest}。
 * <p>
 * 直接调用 run，相当于再启动一次；它也会重写种子店铺，内容不变，不用清理。
 */
@SpringBootTest
class ShopGeoIntegrationTest {

    private static final String NAME_PREFIX = "测试店铺位置-";

    @Autowired
    private ShopGeo shopGeo;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<Long> shopIds = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM shop WHERE name LIKE ?", NAME_PREFIX + "%");
        shopIds.forEach(id -> redis.opsForGeo().remove(ShopGeo.GEO_KEY, id.toString()));
    }

    @Test
    void startupWritesAllShops() {
        long a = insertShop("a", 10, 20);
        long b = insertShop("b", -30, -40);

        shopGeo.run(null);

        // 经度在前：两个 double 写反了编译器发现不了
        assertPosition(a, 10, 20);
        assertPosition(b, -30, -40);
    }

    @Test
    void startupCorrectsStalePosition() {
        long id = insertShop("旧坐标", 10, 20);
        // 上次更新 Redis 失败留下的旧坐标
        redis.opsForGeo().add(ShopGeo.GEO_KEY, new Point(50, 60), String.valueOf(id));

        shopGeo.run(null);

        assertPosition(id, 10, 20);
    }

    @Test
    void startupSkipsOnlyTheShopWithInvalidCoordinate() {
        // 纬度 89 在地理上合法，但 Redis GEO 不支持；不跳过的话整条 GEOADD 都会失败
        long invalid = insertShop("坐标不合法", 10, 89);
        long valid = insertShop("正常", 10, 20);

        shopGeo.run(null);

        assertThat(position(invalid)).isNull();
        assertPosition(valid, 10, 20);
    }

    @Test
    void updateAddsThenOverwrites() {
        long id = insertShop("更新", 10, 20);

        shopGeo.update(id, 10, 20);
        assertPosition(id, 10, 20);

        shopGeo.update(id, 30, 40);
        assertPosition(id, 30, 40);
    }

    private long insertShop(String name, double x, double y) {
        jdbc.update("INSERT INTO shop (name, x, y) VALUES (?, ?, ?)", NAME_PREFIX + name, x, y);
        Long id = jdbc.queryForObject("SELECT id FROM shop WHERE name = ?", Long.class, NAME_PREFIX + name);
        shopIds.add(id);
        return id;
    }

    private Point position(long id) {
        return redis.opsForGeo().position(ShopGeo.GEO_KEY, String.valueOf(id)).getFirst();
    }

    /** GEO 把坐标编码成 52 位整数，读出来有很小的误差。 */
    private void assertPosition(long id, double x, double y) {
        Point point = position(id);
        assertThat(point).isNotNull();
        assertThat(point.getX()).isCloseTo(x, within(0.0001));
        assertThat(point.getY()).isCloseTo(y, within(0.0001));
    }
}
