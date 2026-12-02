package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.pattern.PatternRefService;

/**
 * PUT、DELETE /posts/{id}/like，GET /posts/{id}/likes，以及详情、列表里的 liked。
 * <p>
 * 帖子直接用 SQL 插入（作者是种子用户 1），测试结束后连同 post:liked:{id} 一起删除。
 * PostMapper、StringRedisTemplate、PatternRefService 用 spy：默认走真实逻辑，只有失败的用例让它们抛异常。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostLikeIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private PostMapper postMapper;
    @MockitoSpyBean
    private StringRedisTemplate redis;
    @MockitoSpyBean
    private PatternRefService patternRefService;

    private final List<Long> postIds = new ArrayList<>();
    private String user1;
    private String user2;

    @BeforeEach
    void login() {
        user1 = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        user2 = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        Mockito.reset(redis, postMapper, patternRefService);
        postIds.forEach(id -> redis.delete(key(id)));
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(user1);
        sessions.remove(user2);
    }

    // ---------------------------------------------------------------- 点赞

    @Test
    void likeReturnsNewCountAndIsIdempotent() throws Exception {
        long id = post();

        expect(like(user1, id), true, 1);
        Double firstScore = score(id, 1);
        expect(like(user1, id), true, 1);   // 重复点赞：计数和点赞时间都不变
        expect(like(user2, id), true, 2);

        assertThat(likedInDb(id)).isEqualTo(2);
        assertThat(firstScore).isNotNull().isEqualTo(score(id, 1));
        assertThat(members(id)).containsExactlyInAnyOrder("1", "2");
    }

    @Test
    void unlikeReturnsNewCountAndIsIdempotent() throws Exception {
        long id = post();
        expect(unlike(user1, id), false, 0);   // 没点过赞
        like(user1, id);
        like(user2, id);

        expect(unlike(user1, id), false, 1);
        expect(unlike(user1, id), false, 1);

        assertThat(likedInDb(id)).isEqualTo(1);
        assertThat(members(id)).containsExactly("2");
        expect(like(user1, id), true, 2);      // 取消之后可以再点
    }

    @Test
    void missingOrDeletedPostIsNotFound() throws Exception {
        long deleted = post();
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", deleted);

        for (long id : List.of(deleted, 999_999_999L)) {
            expectNotFound(like(user1, id));
            expectNotFound(unlike(user1, id));
            expectNotFound(mvc.perform(get("/posts/{id}/likes", id)));
            assertThat(redis.hasKey(key(id))).isFalse();
        }
    }

    @Test
    void likeAndUnlikeRequireLogin() throws Exception {
        long id = post();

        mvc.perform(put("/posts/{id}/like", id)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/posts/{id}/like", id)).andExpect(status().isUnauthorized());

        assertThat(redis.hasKey(key(id))).isFalse();
        assertThat(likedInDb(id)).isZero();
    }

    // ---------------------------------------------------------------- 并发

    @Test
    void concurrentRequestsOfSameUserCountOnce() throws Exception {
        long id = post();

        assertThat(concurrently(8, i -> statusOf(put("/posts/{id}/like", id), user1))).containsOnly(200);
        assertThat(likedInDb(id)).isEqualTo(1);

        assertThat(concurrently(8, i -> statusOf(delete("/posts/{id}/like", id), user1))).containsOnly(200);
        assertThat(likedInDb(id)).isZero();
        assertThat(redis.hasKey(key(id))).isFalse();
    }

    @Test
    void concurrentLikesOfDifferentUsersAreAllCounted() throws Exception {
        long id = post();
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            tokens.add(sessions.create(new LoginUser(1000 + i, "并发" + i, "", LoginUser.ROLE_USER)));
        }
        try {
            assertThat(concurrently(8, i -> statusOf(put("/posts/{id}/like", id), tokens.get(i)))).containsOnly(200);
        } finally {
            tokens.forEach(sessions::remove);
        }

        assertThat(likedInDb(id)).isEqualTo(8);
        assertThat(members(id)).hasSize(8);
    }

    // ---------------------------------------------------------------- 失败补偿

    @Test
    void likeIsUndoneWhenPostIsDeletedAfterCheck() throws Exception {
        long id = post();
        PostRow beforeDelete = postMapper.selectById(id);
        jdbc.update("UPDATE post SET deleted = 1 WHERE id = ?", id);
        doReturn(beforeDelete).when(postMapper).selectById(id);   // 检查时还没删除

        expectNotFound(like(user1, id));

        assertThat(redis.hasKey(key(id))).isFalse();
        assertThat(likedInDb(id)).isZero();
    }

    @Test
    void likeIsUndoneWhenDatabaseFails() throws Exception {
        long id = post();
        doThrow(new IllegalStateException("模拟数据库异常")).when(postMapper).incrementLikeCount(anyLong());

        like(user1, id).andExpect(status().isInternalServerError());

        assertThat(redis.hasKey(key(id))).isFalse();
    }

    @Test
    void unlikeRestoresOriginalTimeWhenDatabaseFails() throws Exception {
        long id = liked(1, 12345);
        doThrow(new IllegalStateException("模拟数据库异常")).when(postMapper).decrementLikeCount(anyLong());

        unlike(user1, id).andExpect(status().isInternalServerError());

        assertThat(score(id, 1)).isEqualTo(12345);
        assertThat(likedInDb(id)).isEqualTo(1);
    }

    @Test
    void unlikeRestoresRecordEvenIfLikedBetweenScoreAndRemove() throws Exception {
        long id = liked(1, 12345);
        ZSetOperations<String, String> zSet = spy(redis.opsForZSet());
        // ZSCORE 时还没点赞，ZREM 时已经点了。参数要写具体的值：用 any() 会选中 score(K, Object...) 这个重载
        doReturn(null).when(zSet).score(key(id), "1");
        doReturn(zSet).when(redis).opsForZSet();
        doThrow(new IllegalStateException("模拟数据库异常")).when(postMapper).decrementLikeCount(anyLong());

        unlike(user1, id).andExpect(status().isInternalServerError());

        assertThat(members(id)).containsExactly("1");
    }

    @Test
    void unlikeSucceedsWhenCountIsAlreadyZero() throws Exception {
        long id = liked(1, 12345);
        jdbc.update("UPDATE post SET liked = 0 WHERE id = ?", id);

        expect(unlike(user1, id), false, 0);

        assertThat(redis.hasKey(key(id))).isFalse();
    }

    @Test
    void failedCompensationDoesNotHideOriginalException() throws Exception {
        long id = post();
        doAnswer(invocation -> {
            // 数据库失败时 Redis 也连不上了
            doThrow(new RedisConnectionFailureException("模拟 Redis 异常")).when(redis).opsForZSet();
            throw new IllegalStateException("模拟数据库异常");
        }).when(postMapper).incrementLikeCount(anyLong());

        Exception e = like(user1, id).andExpect(status().isInternalServerError()).andReturn().getResolvedException();

        assertThat(e).isInstanceOf(IllegalStateException.class).hasMessage("模拟数据库异常");
        assertThat(Objects.requireNonNull(e).getSuppressed()).hasSize(1)
                .hasOnlyElementsOfType(RedisConnectionFailureException.class);
    }

    // ---------------------------------------------------------------- 点赞用户

    @Test
    void likersAreEarliestFiveInOrder() throws Exception {
        long id = post();
        // 点赞先后：6、2、5、1、4、3，id 的大小和先后不一致
        int time = 1000;
        for (int userId : List.of(6, 2, 5, 1, 4, 3)) {
            redis.opsForZSet().add(key(id), String.valueOf(userId), time++);
        }

        mvc.perform(get("/posts/{id}/likes", id))   // 匿名可访问
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].id").value(6))
                .andExpect(jsonPath("$[1].id").value(2))
                .andExpect(jsonPath("$[1].nickName").value("像素画师"))
                .andExpect(jsonPath("$[2].id").value(5))
                .andExpect(jsonPath("$[3].id").value(1))
                .andExpect(jsonPath("$[4].id").value(4));
    }

    @Test
    void likersOfPostWithoutLikesIsEmpty() throws Exception {
        mvc.perform(get("/posts/{id}/likes", post()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());
    }

    // ---------------------------------------------------------------- 详情和列表的 liked

    @Test
    void detailAndListShowWhetherViewerLiked() throws Exception {
        long likedByUser1 = post();
        long likedByUser2 = post();
        long likedByNobody = post();
        like(user1, likedByUser1);
        like(user2, likedByUser2);

        assertDetailLiked(likedByUser1, user1, true);
        assertDetailLiked(likedByUser1, user2, false);
        assertDetailLiked(likedByUser1, null, false);

        // 列表按 id 倒序：likedByNobody、likedByUser2、likedByUser1
        clearInvocations(redis);
        mvc.perform(auth(get("/posts").param("size", "3"), user1))
                .andExpect(jsonPath("$.items[0].id").value(likedByNobody))
                .andExpect(jsonPath("$.items[0].liked").value(false))
                .andExpect(jsonPath("$.items[1].liked").value(false))
                .andExpect(jsonPath("$.items[2].liked").value(true))
                .andExpect(jsonPath("$.items[2].likeCount").value(1));
        verify(redis, times(1)).executePipelined(any(RedisCallback.class));   // 一页只有一次往返

        clearInvocations(redis);
        mvc.perform(get("/posts").param("size", "3"))
                .andExpect(jsonPath("$.items[1].liked").value(false))
                .andExpect(jsonPath("$.items[2].liked").value(false));
        verify(redis, never()).executePipelined(any(RedisCallback.class));    // 匿名不查 Redis
    }

    @Test
    void emptyListDoesNotQueryRedis() throws Exception {
        mvc.perform(auth(get("/posts").param("authorId", "999999999"), user1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        verify(redis, never()).executePipelined(any(RedisCallback.class));
    }

    // ---------------------------------------------------------------- 删帖

    @Test
    void deletingPostRemovesLikes() throws Exception {
        long id = liked(2, 12345);

        mvc.perform(auth(delete("/posts/{id}", id), user1)).andExpect(status().isNoContent());

        assertThat(redis.hasKey(key(id))).isFalse();
    }

    @Test
    void likesAreKeptWhenDeleteRollsBack() throws Exception {
        long id = liked(2, 12345);
        long patternId = PostCreateIntegrationTest.pattern(jdbc, "like", 2, 1, false);
        jdbc.update("UPDATE post SET pattern_id = ? WHERE id = ?", patternId, id);
        // 方法正常走完、提交时才回滚：抛异常的话走不到清理点赞那一步，测不出「在事务里就删了」
        doAnswer(invocation -> {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return null;
        }).when(patternRefService).removeReference(anyLong());

        mvc.perform(auth(delete("/posts/{id}", id), user1));

        assertThat(jdbc.queryForObject("SELECT deleted FROM post WHERE id = ?", Integer.class, id)).isZero();
        assertThat(members(id)).containsExactly("2");
    }

    @Test
    void deleteSucceedsEvenIfRemovingLikesFails() throws Exception {
        long id = liked(2, 12345);
        doThrow(new RedisConnectionFailureException("模拟 Redis 异常")).when(redis).delete(key(id));

        mvc.perform(auth(delete("/posts/{id}", id), user1)).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT deleted FROM post WHERE id = ?", Integer.class, id)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions like(String token, long id) throws Exception {
        return mvc.perform(auth(put("/posts/{id}/like", id), token));
    }

    private ResultActions unlike(String token, long id) throws Exception {
        return mvc.perform(auth(delete("/posts/{id}/like", id), token));
    }

    private static MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return token == null ? request : request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private static void expect(ResultActions result, boolean liked, int likeCount) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.liked").value(liked))
                .andExpect(jsonPath("$.likeCount").value(likeCount));
    }

    private static void expectNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
    }

    private void assertDetailLiked(long id, String token, boolean liked) throws Exception {
        mvc.perform(auth(get("/posts/{id}", id), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.liked").value(liked))
                .andExpect(jsonPath("$.likeCount").value(1));
    }

    private int statusOf(MockHttpServletRequestBuilder request, String token) {
        try {
            return mvc.perform(auth(request, token)).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Integer> concurrently(int threads, IntFunction<Integer> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.apply(index);
                }));
            }
            start.countDown();
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String key(long postId) {
        return PostService.LIKED_KEY_PREFIX + postId;
    }

    private Double score(long postId, long userId) {
        return redis.opsForZSet().score(key(postId), String.valueOf(userId));
    }

    private Iterable<String> members(long postId) {
        return redis.opsForZSet().range(key(postId), 0, -1);
    }

    private int likedInDb(long postId) {
        return jdbc.queryForObject("SELECT liked FROM post WHERE id = ?", Integer.class, postId);
    }

    /** 用户 1 的晒成品帖，userId 在 time 点过赞。 */
    private long liked(long userId, long time) {
        long id = post();
        redis.opsForZSet().add(key(id), String.valueOf(userId), time);
        jdbc.update("UPDATE post SET liked = 1 WHERE id = ?", id);
        return id;
    }

    /** 用户 1 的晒成品帖。 */
    private long post() {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> con.prepareStatement(
                "INSERT INTO post (user_id, type, title) VALUES (1, 2, '"
                        + PostCreateIntegrationTest.TITLE_PREFIX + "like')",
                Statement.RETURN_GENERATED_KEYS), keys);
        long id = Objects.requireNonNull(keys.getKey()).longValue();
        postIds.add(id);
        return id;
    }
}
