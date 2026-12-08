package com.cshlands.perler_beads.api.user;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /users/{id}：用户主页信息。
 * <p>
 * 种子数据里用户 1 关注了 2，用户 4 谁都没关注。计数从库里读出来再比对，不写死：
 * 以后的关注测试会改计数，只要它们清理干净，这里就不受影响。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserInfoIntegrationTest {

    /** 没有 user_info 的坏数据用户，用 199 开头的手机号标记，测试后删除。 */
    private static final String BROKEN_PHONE = "19900000000";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;

    private String user1Token;
    private String user4Token;

    @BeforeEach
    void login() {
        user1Token = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        user4Token = sessions.create(new LoginUser(4, "豆友", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM user WHERE phone = ?", BROKEN_PHONE);
        sessions.remove(user1Token);
        sessions.remove(user4Token);
    }

    @Test
    void anonymousSeesProfileWithFollowedFalse() throws Exception {
        Map<String, Object> info = jdbc.queryForMap("SELECT introduce, fans, followee FROM user_info WHERE user_id = 2");

        mvc.perform(get("/users/{id}", 2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(2))
                .andExpect(jsonPath("$.nickName").value("像素画师"))
                .andExpect(jsonPath("$.icon").value(""))
                .andExpect(jsonPath("$.introduce").value(info.get("introduce")))
                .andExpect(jsonPath("$.fanCount").value(((Number) info.get("fans")).intValue()))
                .andExpect(jsonPath("$.followeeCount").value(((Number) info.get("followee")).intValue()))
                .andExpect(jsonPath("$.followed").value(false))
                // 不暴露手机号和角色
                .andExpect(jsonPath("$.phone").doesNotExist())
                .andExpect(jsonPath("$.role").doesNotExist());
    }

    @Test
    void followerSeesFollowedTrue() throws Exception {
        mvc.perform(as(user1Token, 2)).andExpect(status().isOk()).andExpect(jsonPath("$.followed").value(true));
    }

    @Test
    void nonFollowerSeesFollowedFalse() throws Exception {
        // 没关注时 follow 表查不到行：SELECT 1 映射到 int 会因为 null 报 500（审查时复现过），所以用 SELECT EXISTS
        mvc.perform(as(user4Token, 2)).andExpect(status().isOk()).andExpect(jsonPath("$.followed").value(false));
    }

    @Test
    void selfSeesFollowedFalse() throws Exception {
        mvc.perform(as(user1Token, 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.followed").value(false));
    }

    @Test
    void unknownUserIsNotFound() throws Exception {
        mvc.perform(get("/users/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        // 登录用户看不存在的人也是 404，不能先去查关注关系
        mvc.perform(as(user1Token, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    }

    @Test
    void nonNumericIdIsBadRequest() throws Exception {
        mvc.perform(get("/users/abc")).andExpect(status().isBadRequest());
    }

    @Test
    void missingUserInfoIsServerError() throws Exception {
        // 注册时 user 和 user_info 在同一个事务里插入，缺了 user_info 说明数据坏了：500，不能返回 null 的计数
        jdbc.update("INSERT INTO user (phone, nick_name) VALUES (?, ?)", BROKEN_PHONE, "坏数据");
        Long id = jdbc.queryForObject("SELECT id FROM user WHERE phone = ?", Long.class, BROKEN_PHONE);

        mvc.perform(get("/users/{id}", id))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));
    }

    private MockHttpServletRequestBuilder as(String token, long userId) {
        return get("/users/{id}", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
