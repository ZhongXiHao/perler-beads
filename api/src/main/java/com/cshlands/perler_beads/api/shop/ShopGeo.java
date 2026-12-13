package com.cshlands.perler_beads.api.shop;

import com.cshlands.perler_beads.api.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands.DistanceUnit;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation;
import org.springframework.data.redis.connection.RedisGeoCommands.GeoSearchCommandArgs;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 店铺位置：{@code shop:geo} → GEO，所有店放一个 key，member 是店铺 id。是 MySQL 里 x、y 的副本。
 */
@Component
@RequiredArgsConstructor
class ShopGeo implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ShopGeo.class);

    static final String GEO_KEY = "shop:geo";

    private static final double MAX_LONGITUDE = 180;
    /**
     * Redis GEO 支持的最大纬度，不是 90。
     */
    private static final double MAX_LATITUDE = 85.05112878;

    private final StringRedisTemplate redis;
    private final ShopMapper shopMapper;

    /**
     * 坐标能不能存进 Redis GEO。NaN 和任何数比较都是 false，所以用「在范围内」判断，NaN 会得到 false。
     */
    static boolean isValidCoordinate(double x, double y) {
        return Math.abs(x) <= MAX_LONGITUDE && Math.abs(y) <= MAX_LATITUDE;
    }

    /**
     * 半径内的所有店铺，由近到远。
     * <p>
     * 不加 COUNT：GEOSEARCH 没有 offset，而且限制条数后就不知道总数了。店铺只有几十家，全部取出由调用方分页。
     *
     * @param x            经度
     * @param y            纬度
     * @param radiusMeters 半径，单位米
     */
    List<NearbyShop> search(double x, double y, int radiusMeters) {
        GeoResults<GeoLocation<String>> results = redis.opsForGeo().search(
                GEO_KEY,
                GeoReference.fromCoordinate(x, y),
                new Distance(radiusMeters, DistanceUnit.METERS),
                GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending());
        if (results == null) {
            return List.of();
        }
        return results.getContent().stream()
                .map(r -> new NearbyShop(Long.parseLong(r.getContent().getName()), r.getDistance().getValue()))
                .toList();
    }

    /**
     * 更新店铺位置，覆盖原来的。坐标是否合法由调用方检查。
     * 失败只记日志：这时数据库已经改好了，不能让接口返回 500。旧坐标会在下次修改或重启时纠正。
     */
    void update(long shopId, double x, double y) {
        try {
            redis.opsForGeo().add(GEO_KEY, new Point(x, y), String.valueOf(shopId));
        } catch (RuntimeException e) {
            log.warn("更新店铺 {} 的位置失败", shopId, e);
        }
    }

    @Override
    public void run(ApplicationArguments args){
        try {
            List<ShopLocationRow> shops = shopMapper.selectAllLocations();
            List<GeoLocation<String>> locations = new ArrayList<>(shops.size());
            for (ShopLocationRow shop : shops) {
                if (!isValidCoordinate(shop.x(), shop.y())) {
                    log.warn("店铺 {} 坐标不合法：x={} y={}", shop.id(), shop.x(), shop.y());
                    continue;
                }
                locations.add(new GeoLocation<>(String.valueOf(shop.id()), new Point(shop.x(), shop.y())));
            }

            if (!locations.isEmpty()) {
                redis.opsForGeo().add(GEO_KEY, locations);
            }
            log.info("已将 {} 家店铺位置添加到 Redis GEO", locations.size());
        } catch (Exception e) {
            log.error("添加店铺位置到 Redis GEO 失败", e);
        }
    }

    /**
     * @param distance 距离，单位米
     */
    record NearbyShop(long id, double distance) {
    }
}
