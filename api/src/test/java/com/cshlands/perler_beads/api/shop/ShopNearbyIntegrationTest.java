package com.cshlands.perler_beads.api.shop;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /shops/nearby：附近的店。
 * <p>
 * 测试店铺都放在 (10, 10) 附近，离种子店铺（上海）很远，搜索结果里只有测试数据。
 * 只改变纬度来控制距离：纬度差 0.01 度约 1112 米。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ShopNearbyIntegrationTest {

    private static final String NAME_PREFIX = "测试附近的店-";
    private static final double X = 10;
    private static final double Y = 10;
    /** 只写进 Redis、数据库里没有的店。 */
    private static final long MISSING_SHOP_ID = 999_999_999L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @MockitoSpyBean
    private ShopMapper shopMapper;

    private final List<Long> shopIds = new ArrayList<>();
    private String token;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM shop WHERE name LIKE ?", NAME_PREFIX + "%");
        shopIds.forEach(id -> redis.opsForGeo().remove(ShopGeo.GEO_KEY, id.toString()));
        if (token != null) {
            sessions.remove(token);
        }
    }

    @Test
    void nearestFirstWithDistanceInMeters() throws Exception {
        // 先插远的：IN 查询按主键返回，不按 GEO 的顺序重排时这里的顺序会反过来
        long far = insertShop("远", 0.02);
        long near = insertShop("近", 0.01);

        nearby("")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[*].id", contains((int) near, (int) far)))
                .andExpect(jsonPath("$.items[0].distance").value(closeTo(1112.0, 3.0), Double.class))
                .andExpect(jsonPath("$.items[1].distance").value(closeTo(2224.0, 3.0), Double.class))
                .andExpect(jsonPath("$.items[0].name").value(NAME_PREFIX + "近"))
                .andExpect(jsonPath("$.items[0].images", empty()))
                .andExpect(jsonPath("$.items[0].x").value(10.0))
                .andExpect(jsonPath("$.items[0].y").value(10.01))
                .andExpect(jsonPath("$.items[0].ownerId").doesNotExist());
    }

    @Test
    void totalIsTheSameOnEveryPage() throws Exception {
        long c = insertShop("3", 0.03);
        long b = insertShop("2", 0.02);
        long a = insertShop("1", 0.01);

        // 第 1 页的 total 就要是 3：给 GEOSEARCH 加 COUNT 时这里会是 2，前端以为没有下一页
        nearby("&page=1&size=2")
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[*].id", contains((int) a, (int) b)));
        nearby("&page=2&size=2")
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[*].id", contains((int) c)));
        nearby("&page=3&size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items", empty()));
    }

    @Test
    void radiusDefaultsTo5Km() throws Exception {
        long inside = insertShop("4.9 公里", 0.044);
        insertShop("5.1 公里", 0.046);

        nearby("").andExpect(jsonPath("$.items[*].id", contains((int) inside)));
        nearby("&radius=50000").andExpect(jsonPath("$.items", hasSize(2)));
        nearby("&radius=1000").andExpect(jsonPath("$.items", empty()));
    }

    @Test
    void shopMissingInDatabaseIsSkipped() throws Exception {
        addToGeo(MISSING_SHOP_ID, 0.01);
        long exists = insertShop("存在", 0.02);

        nearby("").andExpect(status().isOk()).andExpect(jsonPath("$.items[*].id", contains((int) exists)));
    }

    @Test
    void mineIsTrueForOwner() throws Exception {
        insertShop("店", 0.01);
        token = sessions.create(new LoginUser(5, "豆趣店主", "", LoginUser.ROLE_MERCHANT));

        nearby("").andExpect(jsonPath("$.items[0].mine").value(false));
        mvc.perform(get("/shops/nearby?x=10&y=10").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(jsonPath("$.items[0].mine").value(true));
    }

    @Test
    void shopsAreLoadedInOneQuery() throws Exception {
        insertShop("1", 0.01);
        insertShop("2", 0.02);

        nearby("");

        verify(shopMapper, times(1)).selectByIds(any());
    }

    @Test
    void noShopNearbyDoesNotQueryDatabase() throws Exception {
        // 空集合会生成非法的 IN ()
        nearby("").andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items", empty()));
        verify(shopMapper, never()).selectByIds(any());
    }

    @Test
    void invalidCoordinateIsRejected() throws Exception {
        // 最后一个是经纬度传反；NaN 和任何数比较都是 false，容易漏过范围检查
        for (String xy : List.of("x=181&y=0", "x=-181&y=0", "x=0&y=85.06", "x=0&y=-85.06",
                "x=NaN&y=0", "x=0&y=NaN", "x=Infinity&y=0", "x=31.23&y=121.47")) {
            mvc.perform(get("/shops/nearby?" + xy))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SHOP_COORDINATE_INVALID"));
        }
        mvc.perform(get("/shops/nearby?x=180&y=85.05112878")).andExpect(status().isOk());
    }

    @Test
    void invalidRadiusIsRejected() throws Exception {
        for (int radius : new int[] {0, -1, 50_001}) {
            nearby("&radius=" + radius)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SHOP_RADIUS_INVALID"));
        }
        nearby("&radius=1").andExpect(status().isOk());
    }

    @Test
    void missingOrNonNumericCoordinateIsBadRequest() throws Exception {
        mvc.perform(get("/shops/nearby?x=10")).andExpect(status().isBadRequest());
        mvc.perform(get("/shops/nearby?x=abc&y=10")).andExpect(status().isBadRequest());
    }

    private ResultActions nearby(String extraParams) throws Exception {
        return mvc.perform(get("/shops/nearby?x=10&y=10" + extraParams));
    }

    /** 插入一家在中心点正北方向的店，写进 MySQL 和 GEO，店主是商家 5。 */
    private long insertShop(String name, double latitudeOffset) {
        jdbc.update("INSERT INTO shop (owner_id, name, x, y) VALUES (5, ?, ?, ?)",
                NAME_PREFIX + name, X, Y + latitudeOffset);
        Long id = jdbc.queryForObject("SELECT id FROM shop WHERE name = ?", Long.class, NAME_PREFIX + name);
        addToGeo(id, latitudeOffset);
        return id;
    }

    private void addToGeo(long id, double latitudeOffset) {
        shopIds.add(id);
        redis.opsForGeo().add(ShopGeo.GEO_KEY, new Point(X, Y + latitudeOffset), String.valueOf(id));
    }
}
