package com.cshlands.perler_beads.api.shop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

import tools.jackson.databind.ObjectMapper;

/**
 * 商家管理自己的店：GET /shops/mine、PUT /shops/{id}。
 * <p>
 * 自己插入店铺，不修改种子店铺。店主用一个不存在的用户，这样「我的店铺」里只有测试数据。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ShopManageIntegrationTest {

    private static final String NAME_PREFIX = "测试店铺管理-";
    private static final long OWNER = 999_999_997L;
    private static final long OTHER_MERCHANT = 999_999_996L;
    private static final String IMG1 = "/api/uploads/2026/12/" + "a".repeat(32) + ".png";
    private static final String IMG2 = "/api/uploads/2026/12/" + "b".repeat(32) + ".jpg";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private SqlSessionTemplate sqlSession;
    @MockitoSpyBean
    private ShopMapper shopMapper;

    private final List<Long> shopIds = new ArrayList<>();
    private String ownerToken;
    private String otherToken;
    /** 是店主，但登录态里不是商家。 */
    private String demotedToken;

    @BeforeEach
    void login() {
        ownerToken = sessions.create(new LoginUser(OWNER, "店主", "", LoginUser.ROLE_MERCHANT));
        otherToken = sessions.create(new LoginUser(OTHER_MERCHANT, "别的商家", "", LoginUser.ROLE_MERCHANT));
        demotedToken = sessions.create(new LoginUser(OWNER, "店主", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        shopIds.forEach(id -> {
            jdbc.update("DELETE FROM shop WHERE id = ?", id);
            redis.opsForGeo().remove(ShopGeo.GEO_KEY, id.toString());
        });
        List.of(ownerToken, otherToken, demotedToken).forEach(sessions::remove);
    }

    // ---------- GET /shops/mine ----------

    @Test
    void mineReturnsOnlyMyShops() throws Exception {
        long first = insertShop(OWNER);
        insertShop(OTHER_MERCHANT);
        insertShop(null);
        long second = insertShop(OWNER);

        mine(ownerToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains((int) first, (int) second)))
                .andExpect(jsonPath("$[*].mine", contains(true, true)))
                .andExpect(jsonPath("$[0].ownerId").doesNotExist());
    }

    @Test
    void mineIsEmptyWithoutShopsOrMerchantRole() throws Exception {
        insertShop(OWNER);

        mine(otherToken).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
        mine(demotedToken).andExpect(status().isOk()).andExpect(jsonPath("$", empty()));
        mvc.perform(get("/shops/mine")).andExpect(status().isUnauthorized());
    }

    // ---------- PUT /shops/{id} ----------

    @Test
    void ownerUpdatesAllFields() throws Exception {
        long id = insertShop(OWNER);

        update(id, ownerToken, request())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value(NAME_PREFIX + "新店名"))
                .andExpect(jsonPath("$.images", contains(IMG1, IMG2)))
                .andExpect(jsonPath("$.area").value("新商圈"))
                .andExpect(jsonPath("$.address").value("新地址"))
                .andExpect(jsonPath("$.x").value(30.5))
                .andExpect(jsonPath("$.y").value(40.5))
                .andExpect(jsonPath("$.avgPrice").value(8800))
                .andExpect(jsonPath("$.openHours").value("11:00-21:00"))
                .andExpect(jsonPath("$.mine").value(true))
                // 评分不能由商家修改
                .andExpect(jsonPath("$.score").value(47));

        Map<String, Object> row = row(id);
        assertThat(row).containsEntry("name", NAME_PREFIX + "新店名").containsEntry("images", IMG1 + "," + IMG2)
                .containsEntry("area", "新商圈").containsEntry("address", "新地址")
                .containsEntry("x", 30.5).containsEntry("y", 40.5).containsEntry("open_hours", "11:00-21:00");
        assertThat(((Number) row.get("avg_price")).longValue()).isEqualTo(8800);
        assertThat(((Number) row.get("owner_id")).longValue()).isEqualTo(OWNER);
        // 附近的店跟着变
        Point point = redis.opsForGeo().position(ShopGeo.GEO_KEY, String.valueOf(id)).getFirst();
        assertThat(point.getX()).isCloseTo(30.5, within(0.0001));
        assertThat(point.getY()).isCloseTo(40.5, within(0.0001));
    }

    @Test
    void updateOnlyTouchesThisShop() throws Exception {
        long id = insertShop(OWNER);
        long another = insertShop(OWNER);
        Map<String, Object> before = row(another);

        update(id, ownerToken, request()).andExpect(status().isOk());

        assertThat(row(another)).isEqualTo(before);
    }

    @Test
    void sameContentAgainIsOk() throws Exception {
        // Connector/J 返回匹配行数，内容没变也是 1，不会误报 403
        long id = insertShop(OWNER);
        update(id, ownerToken, request()).andExpect(status().isOk());
        update(id, ownerToken, request()).andExpect(status().isOk());
    }

    @Test
    void omittedOptionalFieldsBecomeEmpty() throws Exception {
        long id = insertShop(OWNER);
        Map<String, Object> body = request();
        List.of("images", "area", "address", "openHours").forEach(body::remove);

        update(id, ownerToken, body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.images", empty()))
                .andExpect(jsonPath("$.area").value(""))
                .andExpect(jsonPath("$.address").value(""))
                .andExpect(jsonPath("$.openHours").value(""));
    }

    @Test
    void onlyMerchantOwnerCanUpdate() throws Exception {
        long id = insertShop(OWNER);
        long unclaimed = insertShop(null);
        Map<String, Object> before = row(id);

        update(id, otherToken, request())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SHOP_FORBIDDEN"));
        update(id, demotedToken, request())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SHOP_FORBIDDEN"));
        update(unclaimed, ownerToken, request())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SHOP_FORBIDDEN"));
        update(Long.MAX_VALUE, ownerToken, request())
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SHOP_NOT_FOUND"));
        mvc.perform(put("/shops/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request()))).andExpect(status().isUnauthorized());

        assertThat(row(id)).isEqualTo(before);
    }

    @Test
    void ownerChangedAfterCheckIsForbidden() throws Exception {
        long id = insertShop(OWNER);
        // 检查通过之后、UPDATE 之前，店主换成了别人
        doAnswer(invocation -> {
            jdbc.update("UPDATE shop SET owner_id = ? WHERE id = ?", OTHER_MERCHANT, id);
            // Mapper 是接口代理，不能 callRealMethod，直接执行同一条 SQL
            return sqlSession.update(ShopMapper.class.getName() + ".update", invocation.getArgument(0));
        }).when(shopMapper).update(any());

        update(id, ownerToken, request())
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SHOP_FORBIDDEN"));

        assertThat(row(id)).containsEntry("name", NAME_PREFIX + "店");
        assertThat(redis.opsForGeo().position(ShopGeo.GEO_KEY, String.valueOf(id)).getFirst()).isNull();
    }

    @Test
    void invalidFieldsAreReported() throws Exception {
        long id = insertShop(OWNER);

        expectFieldError(id, "name", null, "name");
        // 全角空格：trim 去不掉，strip 可以
        expectFieldError(id, "name", "　", "name");
        expectFieldError(id, "name", "店".repeat(65), "name");
        expectFieldError(id, "area", "a".repeat(65), "area");
        expectFieldError(id, "address", "a".repeat(256), "address");
        expectFieldError(id, "x", null, "x");
        expectFieldError(id, "y", null, "y");
        expectFieldError(id, "avgPrice", null, "avgPrice");
        expectFieldError(id, "avgPrice", -1, "avgPrice");
        expectFieldError(id, "images", Collections.nCopies(10, IMG1), "images");
        // 数组里有 null 也要指出是哪个字段
        expectFieldError(id, "images", Arrays.asList(IMG1, null), "images");
    }

    @Test
    void openHoursFormat() throws Exception {
        long id = insertShop(OWNER);

        // 结束早于开始表示营业到第二天
        for (String valid : List.of("", "00:00-23:59", "18:00-02:00", "10:00-00:00")) {
            update(id, ownerToken, requestWith("openHours", valid))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.openHours").value(valid));
        }
        for (String invalid : List.of("10:00", "10:00-22:00-", "10:00:30-22:00", "9:00-22:00", "10:00-24:00",
                "10:60-22:00", "10:00 - 22:00", "全天")) {
            expectFieldError(id, "openHours", invalid, "openHours");
        }
    }

    @Test
    void invalidImagesAndCoordinatesAreRejected() throws Exception {
        long id = insertShop(OWNER);

        for (List<String> images : List.of(List.of("https://example.com/a.png"), List.of(IMG1, IMG1))) {
            update(id, ownerToken, requestWith("images", images))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SHOP_IMAGES_INVALID"));
        }
        update(id, ownerToken, requestWith("y", 89))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("SHOP_COORDINATE_INVALID"));
        assertThat(row(id)).containsEntry("name", NAME_PREFIX + "店");
    }

    private void expectFieldError(long id, String field, Object value, String errorField) throws Exception {
        update(id, ownerToken, requestWith(field, value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[*].field", hasItem(startsWith(errorField))));
    }

    private static Map<String, Object> request() {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "  " + NAME_PREFIX + "新店名 ");
        body.put("images", List.of(IMG1, IMG2));
        body.put("area", "新商圈");
        body.put("address", "新地址");
        body.put("x", 30.5);
        body.put("y", 40.5);
        body.put("avgPrice", 8800);
        body.put("openHours", "11:00-21:00");
        return body;
    }

    private static Map<String, Object> requestWith(String field, Object value) {
        Map<String, Object> body = request();
        body.put(field, value);
        return body;
    }

    private ResultActions mine(String token) throws Exception {
        return mvc.perform(get("/shops/mine").header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions update(long id, String token, Map<String, Object> body) throws Exception {
        return mvc.perform(put("/shops/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private Map<String, Object> row(long id) {
        return jdbc.queryForMap("SELECT * FROM shop WHERE id = ?", id);
    }

    private long insertShop(Long ownerId) {
        jdbc.update("INSERT INTO shop (owner_id, name, x, y, score) VALUES (?, ?, 10, 20, 47)", ownerId, NAME_PREFIX + "店");
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM shop WHERE name = ?", Long.class, NAME_PREFIX + "店");
        shopIds.add(id);
        return id;
    }
}
