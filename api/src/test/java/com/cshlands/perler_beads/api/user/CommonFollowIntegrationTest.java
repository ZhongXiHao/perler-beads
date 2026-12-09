package com.cshlands.perler_beads.api.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

/**
 * GET /users/{id}/common-follows。
 * <p>
 * 种子数据：1 关注 2、3；2 关注 1、3；3 关注 1；4 没关注任何人。所以 1 和 2 的共同关注是 3，1 和 3 没有共同关注。
 * 每个用例前后删掉 follows:1~4，从冷缓存开始；需要更多用户时插入手机号 1990001 开头的用户，用例后删除。
 */
@SpringBootTest
@AutoConfigureMockMvc
class CommonFollowIntegrationTest {

    private static final String TEMP_PHONE_PREFIX = "1990001";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @MockitoSpyBean
    private FollowMapper followMapper;

    private String token1;
    private String token2;
    private String token4;
    private final Map<Long, Map<String, Object>> counts = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        token1 = sessions.create(new LoginUser(1, "u1", "", LoginUser.ROLE_USER));
        token2 = sessions.create(new LoginUser(2, "u2", "", LoginUser.ROLE_USER));
        token4 = sessions.create(new LoginUser(4, "u4", "", LoginUser.ROLE_USER));
        for (long id = 1; id <= 4; id++) {
            counts.put(id, jdbc.queryForMap("SELECT fans, followee FROM user_info WHERE user_id = ?", id));
        }
        deleteFollowSets();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM follow WHERE follow_user_id = 4 AND user_id IN (1, 2)");
        jdbc.update("DELETE FROM follow WHERE follow_user_id IN (SELECT id FROM user WHERE phone LIKE ?)", TEMP_PHONE_PREFIX + "%");
        jdbc.update("DELETE FROM user WHERE phone LIKE ?", TEMP_PHONE_PREFIX + "%");
        counts.forEach((id, c) -> jdbc.update("UPDATE user_info SET fans = ?, followee = ? WHERE user_id = ?",
                c.get("fans"), c.get("followee"), id));
        deleteFollowSets();
        sessions.remove(token1);
        sessions.remove(token2);
        sessions.remove(token4);
    }

    @Test
    void coldCacheIsRebuiltAndReturnsCommonFollowees() throws Exception {
        // 审查时：intersect 不会返回 null，「!= null」恒成立，冷缓存永远返回空列表
        mvc.perform(common(token1, 2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].nickName").value("豆豆收藏家"))
                .andExpect(jsonPath("$[0].followed").value(true));

        assertThat(redis.opsForSet().members(key(1))).containsExactlyInAnyOrder("2", "3");
        assertThat(redis.opsForSet().members(key(2))).containsExactlyInAnyOrder("1", "3");
        // 1 天 + 0~1 小时
        long ttl = redis.getExpire(key(1), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(86_400L - 5, 86_400L + 3_600);
    }

    @Test
    void warmCacheDoesNotQueryDatabase() throws Exception {
        mvc.perform(common(token1, 2)).andExpect(status().isOk());
        clearInvocations(followMapper);

        mvc.perform(common(token1, 2)).andExpect(jsonPath("$[0].id").value(3));

        verify(followMapper, never()).selectAllFolloweeIds(anyLong());
        verify(followMapper, never()).selectCommonFolloweeIds(anyLong(), anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void noCommonFolloweesWithBothSetsCachedDoesNotRebuild() throws Exception {
        // 1 和 3 没有共同关注：交集为空时 EXISTS 发现两个集合都在，不重建
        mvc.perform(common(token1, 3)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        assertThat(redis.hasKey(key(3))).isTrue();
        clearInvocations(followMapper);

        mvc.perform(common(token1, 3)).andExpect(jsonPath("$.length()").value(0));

        verify(followMapper, never()).selectAllFolloweeIds(anyLong());
    }

    @Test
    void userFollowingNobodyHasNoSetAndEmptyResult() throws Exception {
        // 4 没关注任何人：Redis 不存空 Set，重建出空集合时直接返回，不写 key
        mvc.perform(common(token4, 1)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        assertThat(redis.hasKey(key(4))).isFalse();
    }

    @Test
    void sortedNumericallyAndCappedAt100() throws Exception {
        // 1 和 2 再一起关注 101 个新用户，共同关注 102 人：只返回 100 个，按 id 从小到大，3 排第一。
        // 审查时 String 强转 Long 会抛 ClassCastException；按数字还是按字符串排见 FollowServiceSortTest
        // （自增 id 位数通常相同，这里区分不出来）
        List<Long> ids = insertTempUsers(101);
        List<Object[]> rows = new ArrayList<>();
        for (Long id : ids) {
            rows.add(new Object[]{1L, id});
            rows.add(new Object[]{2L, id});
        }
        jdbc.batchUpdate("INSERT INTO follow (user_id, follow_user_id) VALUES (?, ?)", rows);

        String body = mvc.perform(common(token1, 2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(FollowService.COMMON_FOLLOWS_LIMIT))
                .andExpect(jsonPath("$[0].id").value(3))
                .andReturn().getResponse().getContentAsString();
        List<Number> returned = JsonPath.read(body, "$[*].id");
        List<Long> asLongs = returned.stream().map(Number::longValue).toList();
        assertThat(asLongs).isSorted();
        assertThat(asLongs.get(99)).isEqualTo(ids.get(98));   // 3 + 新用户里最小的 99 个
    }

    @Test
    void followThroughApiIsVisibleInCommonFollows() throws Exception {
        // 预热缓存后，1 和 2 都通过接口关注 4：关注提交后删 follows:{我}，再查时重建，能看到 4
        mvc.perform(common(token1, 2)).andExpect(jsonPath("$.length()").value(1));

        mvc.perform(put("/users/{id}/follow", 4).header(HttpHeaders.AUTHORIZATION, "Bearer " + token1)).andExpect(status().isOk());
        mvc.perform(put("/users/{id}/follow", 4).header(HttpHeaders.AUTHORIZATION, "Bearer " + token2)).andExpect(status().isOk());

        mvc.perform(common(token1, 2))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[1].id").value(4));
    }

    @Test
    void selfUnknownAndAnonymous() throws Exception {
        mvc.perform(common(token1, 1)).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(common(token1, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mvc.perform(get("/users/{id}/common-follows", 2)).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 工具方法

    private MockHttpServletRequestBuilder common(String token, long userId) {
        return get("/users/{id}/common-follows", userId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private static String key(long userId) {
        return FollowService.FOLLOW_CACHE_KEY_PREFIX + userId;
    }

    private void deleteFollowSets() {
        redis.delete(List.of(key(1), key(2), key(3), key(4)));
    }

    /** 插入 n 个临时用户（不建 user_info，这里用不到），返回按 id 从小到大的 id。 */
    private List<Long> insertTempUsers(int n) {
        List<Object[]> users = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            users.add(new Object[]{TEMP_PHONE_PREFIX + String.format("%04d", i), "临时" + i});
        }
        jdbc.batchUpdate("INSERT INTO user (phone, nick_name) VALUES (?, ?)", users);
        return jdbc.queryForList("SELECT id FROM user WHERE phone LIKE ? ORDER BY id", Long.class, TEMP_PHONE_PREFIX + "%");
    }
}
