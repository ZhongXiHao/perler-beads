package com.cshlands.perler_beads.api.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * PUT /users/{id}/follow（关注）和 DELETE /users/{id}/follow（取关）。
 * <p>
 * 用种子用户 3、4：种子数据里 3 和 4 之间没有关注关系。每个用例前记下两人的计数，
 * 用例后删掉 3、4 之间的关注行、把计数改回去，不影响其他测试和开发数据。
 */
@SpringBootTest
@AutoConfigureMockMvc
class FollowIntegrationTest {

    private static final long U3 = 3;
    private static final long U4 = 4;
    /** 没有 user_info 的坏数据用户，测试后删除。 */
    private static final String BROKEN_PHONE = "19900000001";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    private String token3;
    private String token4;
    private Map<String, Object> counts3;
    private Map<String, Object> counts4;

    @BeforeEach
    void setUp() {
        token3 = sessions.create(new LoginUser(U3, "u3", "", LoginUser.ROLE_USER));
        token4 = sessions.create(new LoginUser(U4, "u4", "", LoginUser.ROLE_USER));
        removeFollows();
        counts3 = counts(U3);
        counts4 = counts(U4);
    }

    @AfterEach
    void cleanUp() {
        removeFollows();
        restore(U3, counts3);
        restore(U4, counts4);
        jdbc.update("DELETE FROM follow WHERE follow_user_id IN (SELECT id FROM user WHERE phone = ?)", BROKEN_PHONE);
        jdbc.update("DELETE FROM user WHERE phone = ?", BROKEN_PHONE);
        redis.delete(List.of(FollowService.FOLLOW_CACHE_KEY_PREFIX + U3, FollowService.FOLLOW_CACHE_KEY_PREFIX + U4));
        sessions.remove(token3);
        sessions.remove(token4);
    }

    @Test
    void followInsertsRowAndUpdatesBothCounts() throws Exception {
        mvc.perform(follow(token4, U3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.followed").value(true))
                .andExpect(jsonPath("$.fanCount").value(fans(counts3) + 1));

        assertThat(followRows(U4, U3)).isEqualTo(1);
        assertThat(fans(counts(U3))).isEqualTo(fans(counts3) + 1);
        assertThat(followee(counts(U4))).isEqualTo(followee(counts4) + 1);
        // 对方的关注数、自己的粉丝数不变
        assertThat(followee(counts(U3))).isEqualTo(followee(counts3));
        assertThat(fans(counts(U4))).isEqualTo(fans(counts4));
        // 主页上能看到已关注
        mvc.perform(get("/users/{id}", U3).header(HttpHeaders.AUTHORIZATION, "Bearer " + token4))
                .andExpect(jsonPath("$.followed").value(true));
    }

    @Test
    void followingAgainIsIdempotent() throws Exception {
        mvc.perform(follow(token4, U3)).andExpect(status().isOk());
        mvc.perform(follow(token4, U3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.followed").value(true))
                .andExpect(jsonPath("$.fanCount").value(fans(counts3) + 1));

        assertThat(fans(counts(U3))).isEqualTo(fans(counts3) + 1);
        assertThat(followee(counts(U4))).isEqualTo(followee(counts4) + 1);
    }

    @Test
    void concurrentSameFollowCountsOnce() throws Exception {
        // 「先查是否关注过再插入」时多个请求都会以为没关注过；以 INSERT IGNORE 的影响行数为准只加一次
        runConcurrently(10, i -> follow(token4, U3));

        assertThat(followRows(U4, U3)).isEqualTo(1);
        assertThat(fans(counts(U3))).isEqualTo(fans(counts3) + 1);
        assertThat(followee(counts(U4))).isEqualTo(followee(counts4) + 1);
    }

    @Test
    void mutualFollowAtTheSameTimeDoesNotDeadlock() throws Exception {
        // 3 关注 4 和 4 关注 3 同时发生：两条计数按 user_id 从小到大更新，不会互相等待。
        // 死锁有随机性，跑多轮；出现死锁时 MySQL 回滚其中一个事务，接口会返回 500
        for (int round = 0; round < 10; round++) {
            runConcurrently(2, i -> i == 0 ? follow(token3, U4) : follow(token4, U3));
            assertThat(followRows(U3, U4)).isEqualTo(1);
            assertThat(followRows(U4, U3)).isEqualTo(1);
            assertThat(fans(counts(U3))).isEqualTo(fans(counts3) + 1);
            assertThat(fans(counts(U4))).isEqualTo(fans(counts4) + 1);
            removeFollows();
            restore(U3, counts3);
            restore(U4, counts4);
        }
    }

    @Test
    void followingSelfIsBadRequest() throws Exception {
        mvc.perform(follow(token4, U4))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER_FOLLOW_SELF"));
        assertThat(followRows(U4, U4)).isZero();
    }

    @Test
    void followingUnknownUserIsNotFound() throws Exception {
        mvc.perform(follow(token4, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        assertThat(followee(counts(U4))).isEqualTo(followee(counts4));
    }

    @Test
    void anonymousIsUnauthorized() throws Exception {
        mvc.perform(put("/users/{id}/follow", U3)).andExpect(status().isUnauthorized());
    }

    @Test
    void followEvictsOwnFollowSetAfterCommit() throws Exception {
        String key = FollowService.FOLLOW_CACHE_KEY_PREFIX + U4;
        redis.opsForSet().add(key, "1");

        mvc.perform(follow(token4, U3)).andExpect(status().isOk());

        assertThat(redis.hasKey(key)).isFalse();
    }

    @Test
    void failedFollowRollsBackAndKeepsFollowSet() throws Exception {
        // 对方缺 user_info：粉丝数 +1 影响 0 行，抛 IllegalStateException。
        // 已经插入的关注行、已经加上的关注数都要回滚，事务没提交也不能删缓存
        jdbc.update("INSERT INTO user (phone, nick_name) VALUES (?, ?)", BROKEN_PHONE, "坏数据");
        Long brokenId = jdbc.queryForObject("SELECT id FROM user WHERE phone = ?", Long.class, BROKEN_PHONE);
        String key = FollowService.FOLLOW_CACHE_KEY_PREFIX + U4;
        redis.opsForSet().add(key, "1");

        mvc.perform(follow(token4, brokenId))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"));

        assertThat(followRows(U4, brokenId)).isZero();
        assertThat(followee(counts(U4))).isEqualTo(followee(counts4));
        assertThat(redis.hasKey(key)).isTrue();
    }

    // ---------------------------------------------------------------- 取关

    @Test
    void unfollowDeletesRowAndRestoresCounts() throws Exception {
        mvc.perform(follow(token4, U3)).andExpect(status().isOk());
        String key = FollowService.FOLLOW_CACHE_KEY_PREFIX + U4;
        redis.opsForSet().add(key, "1");

        mvc.perform(unfollow(token4, U3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.followed").value(false))
                .andExpect(jsonPath("$.fanCount").value(fans(counts3)));

        assertThat(followRows(U4, U3)).isZero();
        assertThat(counts(U3)).isEqualTo(counts3);
        assertThat(counts(U4)).isEqualTo(counts4);
        assertThat(redis.hasKey(key)).isFalse();
        mvc.perform(get("/users/{id}", U3).header(HttpHeaders.AUTHORIZATION, "Bearer " + token4))
                .andExpect(jsonPath("$.followed").value(false));
    }

    @Test
    void unfollowWithoutFollowingIsIdempotent() throws Exception {
        // 没关注过：200，计数不变，也不删缓存（关注集合没有变化）
        String key = FollowService.FOLLOW_CACHE_KEY_PREFIX + U4;
        redis.opsForSet().add(key, "1");

        mvc.perform(unfollow(token4, U3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.followed").value(false))
                .andExpect(jsonPath("$.fanCount").value(fans(counts3)));

        assertThat(counts(U3)).isEqualTo(counts3);
        assertThat(counts(U4)).isEqualTo(counts4);
        assertThat(redis.hasKey(key)).isTrue();
    }

    @Test
    void concurrentSameUnfollowCountsOnce() throws Exception {
        // 先查再删的话多个请求都会以为还关注着，计数减多次；以 DELETE 的影响行数为准只减一次。
        // 3 原本至少有 2 个粉丝（种子数据），减多次时能看出来，不会被 > 0 挡住
        mvc.perform(follow(token4, U3)).andExpect(status().isOk());

        runConcurrently(10, i -> unfollow(token4, U3));

        assertThat(followRows(U4, U3)).isZero();
        assertThat(counts(U3)).isEqualTo(counts3);
        assertThat(counts(U4)).isEqualTo(counts4);
    }

    @Test
    void mutualUnfollowAtTheSameTimeDoesNotDeadlock() throws Exception {
        for (int round = 0; round < 10; round++) {
            mvc.perform(follow(token3, U4)).andExpect(status().isOk());
            mvc.perform(follow(token4, U3)).andExpect(status().isOk());

            runConcurrently(2, i -> i == 0 ? unfollow(token3, U4) : unfollow(token4, U3));

            assertThat(followRows(U3, U4)).isZero();
            assertThat(followRows(U4, U3)).isZero();
            assertThat(counts(U3)).isEqualTo(counts3);
            assertThat(counts(U4)).isEqualTo(counts4);
        }
    }

    @Test
    void unfollowWithDriftedCountStillSucceeds() throws Exception {
        // 关注关系在，但 4 的关注数已经是 0（计数漂移）：followee > 0 挡住减成负数，
        // 只记日志，关注关系照样删掉，对方的粉丝数照常减 1
        mvc.perform(follow(token4, U3)).andExpect(status().isOk());
        jdbc.update("UPDATE user_info SET followee = 0 WHERE user_id = ?", U4);

        mvc.perform(unfollow(token4, U3))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fanCount").value(fans(counts3)));

        assertThat(followRows(U4, U3)).isZero();
        assertThat(followee(counts(U4))).isZero();
        assertThat(fans(counts(U3))).isEqualTo(fans(counts3));
    }

    @Test
    void unfollowSelfUnknownAndAnonymous() throws Exception {
        mvc.perform(unfollow(token4, U4))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER_FOLLOW_SELF"));
        mvc.perform(unfollow(token4, Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("USER_NOT_FOUND"));
        mvc.perform(delete("/users/{id}/follow", U3)).andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 工具方法

    private MockHttpServletRequestBuilder follow(String token, long followeeId) {
        return put("/users/{id}/follow", followeeId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private MockHttpServletRequestBuilder unfollow(String token, long followeeId) {
        return delete("/users/{id}/follow", followeeId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private interface RequestFactory {
        MockHttpServletRequestBuilder build(int i);
    }

    /** 同时发出 n 个请求，全部要 200。 */
    private void runConcurrently(int n, RequestFactory factory) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                MockHttpServletRequestBuilder request = factory.build(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    return mvc.perform(request).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> f : futures) {
                assertThat(f.get(10, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private void removeFollows() {
        jdbc.update("DELETE FROM follow WHERE (user_id = ? AND follow_user_id = ?) OR (user_id = ? AND follow_user_id = ?)",
                U3, U4, U4, U3);
    }

    private Map<String, Object> counts(long userId) {
        return jdbc.queryForMap("SELECT fans, followee FROM user_info WHERE user_id = ?", userId);
    }

    private void restore(long userId, Map<String, Object> counts) {
        jdbc.update("UPDATE user_info SET fans = ?, followee = ? WHERE user_id = ?",
                counts.get("fans"), counts.get("followee"), userId);
    }

    private int followRows(long userId, long followeeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM follow WHERE user_id = ? AND follow_user_id = ?",
                Integer.class, userId, followeeId);
    }

    private static int fans(Map<String, Object> counts) {
        return ((Number) counts.get("fans")).intValue();
    }

    private static int followee(Map<String, Object> counts) {
        return ((Number) counts.get("followee")).intValue();
    }
}
