package com.cshlands.perler_beads.api.shop;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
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
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /shops/{id}：店铺详情。
 * <p>
 * 自己插入店铺，不用种子店铺：种子店铺以后能通过接口修改，字段不固定。店主用种子商家 5，另一个商家是 6。
 */
@SpringBootTest
@AutoConfigureMockMvc
class ShopDetailIntegrationTest {

    private static final String NAME_PREFIX = "测试店铺详情-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> tokens = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM shop WHERE name LIKE ?", NAME_PREFIX + "%");
        tokens.forEach(sessions::remove);
    }

    @Test
    void anonymousSeesAllFields() throws Exception {
        long id = insertShop(5L, "/api/uploads/a.png,/api/uploads/b.png");

        getShop(id, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value(NAME_PREFIX + "店"))
                .andExpect(jsonPath("$.images", contains("/api/uploads/a.png", "/api/uploads/b.png")))
                .andExpect(jsonPath("$.area").value("五角场"))
                .andExpect(jsonPath("$.address").value("淞沪路 1 号"))
                // x 是经度、y 是纬度，两个 double 写反了编译器发现不了
                .andExpect(jsonPath("$.x").value(121.5))
                .andExpect(jsonPath("$.y").value(31.3))
                .andExpect(jsonPath("$.avgPrice").value(6800))
                .andExpect(jsonPath("$.score").value(47))
                .andExpect(jsonPath("$.openHours").value("10:00-22:00"))
                .andExpect(jsonPath("$.mine").value(false))
                // 不暴露店主的用户 id
                .andExpect(jsonPath("$.ownerId").doesNotExist());
    }

    @Test
    void noImagesIsEmptyArray() throws Exception {
        // "".split(",") 得到的是 [""]，不能直接返回
        getShop(insertShop(5L, ""), null).andExpect(status().isOk()).andExpect(jsonPath("$.images", empty()));
    }

    @Test
    void mineIsTrueOnlyForMerchantOwner() throws Exception {
        long id = insertShop(5L, "");

        getShop(id, login(5, LoginUser.ROLE_MERCHANT)).andExpect(jsonPath("$.mine").value(true));
        getShop(id, login(6, LoginUser.ROLE_MERCHANT)).andExpect(jsonPath("$.mine").value(false));
        // 是店主但登录态里不是商家：写操作会被拒绝，所以也不显示「管理」按钮
        getShop(id, login(5, LoginUser.ROLE_USER)).andExpect(jsonPath("$.mine").value(false));
    }

    @Test
    void unclaimedShopIsNobodys() throws Exception {
        long id = insertShop(null, "");

        // 匿名用户和未认领的店两边都是 null，不能当成相等
        getShop(id, null).andExpect(status().isOk()).andExpect(jsonPath("$.mine").value(false));
        getShop(id, login(5, LoginUser.ROLE_MERCHANT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mine").value(false));
    }

    @Test
    void unknownShopIsNotFound() throws Exception {
        getShop(Long.MAX_VALUE, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SHOP_NOT_FOUND"));
    }

    @Test
    void nonNumericIdIsBadRequest() throws Exception {
        mvc.perform(get("/shops/abc")).andExpect(status().isBadRequest());
    }

    private long insertShop(Long ownerId, String images) {
        String name = NAME_PREFIX + "店";
        jdbc.update("INSERT INTO shop (owner_id, name, images, area, address, x, y, avg_price, score, open_hours) "
                + "VALUES (?, ?, ?, '五角场', '淞沪路 1 号', 121.5, 31.3, 6800, 47, '10:00-22:00')", ownerId, name, images);
        return jdbc.queryForObject("SELECT MAX(id) FROM shop WHERE name = ?", Long.class, name);
    }

    private String login(long userId, int role) {
        String token = sessions.create(new LoginUser(userId, "测试用户", "", role));
        tokens.add(token);
        return token;
    }

    private ResultActions getShop(long id, String token) throws Exception {
        var request = get("/shops/{id}", id);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(request);
    }
}
