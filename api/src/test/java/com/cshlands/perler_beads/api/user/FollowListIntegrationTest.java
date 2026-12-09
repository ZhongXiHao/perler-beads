package com.cshlands.perler_beads.api.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /users/{id}/followees（关注列表）和 GET /users/{id}/fans（粉丝列表）。
 * <p>
 * 种子数据（按 follow.id 顺序）：1→2、1→3、2→1、2→3、3→1。所以用户 1 的关注列表是 3、2，粉丝列表也是 3、2
 * （3→1 比 2→1 晚）；用户 3 的粉丝列表是 2、1；用户 4 没有关注也没有粉丝。
 * 需要新的关注关系时直接插 follow 表（不经过接口，计数不变），用例后删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
class FollowListIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private FollowMapper followMapper;

    private String token1;
    private String token2;
    private String token3;

    @BeforeEach
    void setUp() {
        token1 = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        token2 = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
        token3 = sessions.create(new LoginUser(3, "豆豆收藏家", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM follow WHERE user_id = 1 AND follow_user_id = 4");
        sessions.remove(token1);
        sessions.remove(token2);
        sessions.remove(token3);
    }

    @Test
    void defaultPageListsMostRecentFirst() throws Exception {
        // 分页参数传反时（LIMIT 页码 OFFSET 每页条数），默认请求是 LIMIT 1 OFFSET 20，返回空列表（审查时复现过）
        mvc.perform(get("/users/{id}/followees", 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.items[1].id").value(2))
                .andExpect(jsonPath("$.items[1].nickName").value("像素画师"))
                .andExpect(jsonPath("$.items[1].icon").value(""))
                .andExpect(jsonPath("$.items[1].followed").value(false));
    }

    @Test
    void pagesDoNotRepeatOrSkip() throws Exception {
        mvc.perform(get("/users/{id}/followees?page=1&size=1", 1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.total").value(2));
        mvc.perform(get("/users/{id}/followees?page=2&size=1", 1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(2));
        // 超出范围：空列表，total 照常
        mvc.perform(get("/users/{id}/followees?page=3&size=1", 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void newFollowComesFirst() throws Exception {
        jdbc.update("INSERT INTO follow (user_id, follow_user_id) VALUES (1, 4)");

        mvc.perform(get("/users/{id}/followees", 1))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].id").value(4))
                .andExpect(jsonPath("$.items[1].id").value(3))
                .andExpect(jsonPath("$.items[2].id").value(2));
    }

    @Test
    void followedIsFromTheViewersPointOfView() throws Exception {
        // 用户 2 看用户 1 关注的人：3 是 2 也关注了的；2 是自己，false
        mvc.perform(as(token2, 1))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.items[0].followed").value(true))
                .andExpect(jsonPath("$.items[1].id").value(2))
                .andExpect(jsonPath("$.items[1].followed").value(false));
        // 用户 1 看自己关注的人：全部 true
        mvc.perform(as(token1, 1))
                .andExpect(jsonPath("$.items[0].followed").value(true))
                .andExpect(jsonPath("$.items[1].followed").value(true));
        // 匿名：全部 false
        mvc.perform(get("/users/{id}/followees", 1))
                .andExpect(jsonPath("$.items[0].followed").value(false))
                .andExpect(jsonPath("$.items[1].followed").value(false));
    }

    @Test
    void followedIsQueriedOncePerPage() throws Exception {
        clearInvocations(followMapper);

        mvc.perform(as(token2, 1)).andExpect(status().isOk());

        verify(followMapper, times(1)).selectFollowedIn(anyLong(), anyCollection());
        verify(followMapper, never()).isFollowed(any(), any());
    }

    @Test
    void anonymousDoesNotQueryFollowed() throws Exception {
        clearInvocations(followMapper);

        mvc.perform(get("/users/{id}/followees", 1)).andExpect(status().isOk());

        verify(followMapper, never()).selectFollowedIn(anyLong(), anyCollection());
    }

    @Test
    void userWithoutFolloweesGetsEmptyPage() throws Exception {
        mvc.perform(get("/users/{id}/followees", 4))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void unknownUserIsNotFound() throws Exception {
        mvc.perform(get("/users/{id}/followees", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    }

    // ---------------------------------------------------------------- 粉丝列表

    @Test
    void fansListMostRecentFirstAndPages() throws Exception {
        mvc.perform(get("/users/{id}/fans", 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.items[1].id").value(2))
                .andExpect(jsonPath("$.items[1].nickName").value("像素画师"))
                .andExpect(jsonPath("$.items[0].followed").value(false))
                .andExpect(jsonPath("$.items[1].followed").value(false));
        mvc.perform(get("/users/{id}/fans?page=2&size=1", 1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(2))
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    void newFanComesFirst() throws Exception {
        jdbc.update("INSERT INTO follow (user_id, follow_user_id) VALUES (1, 4)");

        mvc.perform(get("/users/{id}/fans", 4))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(1));
    }

    @Test
    void fansFollowedMeansViewerFollowsThem() throws Exception {
        // followed 是「访问者是否关注了列表里的人」，不是「列表里的人是否关注了访问者」。
        // 用户 3 看用户 1 的粉丝：3 没关注 2，但 2 关注了 3，方向反了会把 2 显示成已关注（审查时复现过）
        mvc.perform(fansAs(token3, 1))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.items[0].followed").value(false))   // 自己
                .andExpect(jsonPath("$.items[1].id").value(2))
                .andExpect(jsonPath("$.items[1].followed").value(false));
        // 用户 2 看用户 1 的粉丝：2 关注了 3；3 没关注 2，方向反了这里会是 false
        mvc.perform(fansAs(token2, 1))
                .andExpect(jsonPath("$.items[0].id").value(3))
                .andExpect(jsonPath("$.items[0].followed").value(true))
                .andExpect(jsonPath("$.items[1].followed").value(false));   // 自己
    }

    @Test
    void fansFollowedIsQueriedOncePerPage() throws Exception {
        clearInvocations(followMapper);

        mvc.perform(fansAs(token2, 1)).andExpect(status().isOk());

        verify(followMapper, times(1)).selectFollowedIn(anyLong(), anyCollection());
        verify(followMapper, never()).isFollowed(any(), any());
    }

    @Test
    void fansOfUserWithoutFansAndUnknownUser() throws Exception {
        mvc.perform(get("/users/{id}/fans", 4))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/users/{id}/fans", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
    }

    private MockHttpServletRequestBuilder fansAs(String token, long userId) {
        return get("/users/{id}/fans", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private MockHttpServletRequestBuilder as(String token, long userId) {
        return get("/users/{id}/followees", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
