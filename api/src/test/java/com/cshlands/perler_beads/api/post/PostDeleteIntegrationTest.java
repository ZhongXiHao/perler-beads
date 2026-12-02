package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.cshlands.perler_beads.api.pattern.PatternRefService;

/**
 * DELETE /posts/{id}。
 * <p>
 * 帖子和图纸都直接用 SQL 插入，作者是种子用户 1，图纸属于用户 2。标题前缀和清理方法同 {@link PostCreateIntegrationTest}。
 * PatternRefService 用 spy：默认走真实逻辑，只有回滚的用例让它抛异常。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostDeleteIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private PostMapper postMapper;

    @MockitoSpyBean
    private PatternRefService patternRefService;

    private String author;
    private String other;

    @BeforeEach
    void login() {
        author = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        other = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(author);
        sessions.remove(other);
    }

    @Test
    void authorDeletesPostAndReleasesPattern() throws Exception {
        long patternId = pattern(3);
        long postId = post(patternId);

        deletePost(author, postId).andExpect(status().isNoContent());

        assertThat(deleted(postId)).isEqualTo(1);   // 软删除，行还在
        assertThat(refCount(patternId)).isEqualTo(2);
        mvc.perform(get("/posts/{id}", postId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
    }

    @Test
    void postWithoutPatternCanBeDeleted() throws Exception {
        long postId = post(null);

        deletePost(author, postId).andExpect(status().isNoContent());

        assertThat(deleted(postId)).isEqualTo(1);
    }

    @Test
    void patternIsReleasedEvenIfUnpublishedOrDeleted() throws Exception {
        long unpublished = pattern(3);
        long removed = pattern(3);
        long post1 = post(unpublished);
        long post2 = post(removed);
        jdbc.update("UPDATE pattern SET status = 0 WHERE id = ?", unpublished);
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", removed);

        deletePost(author, post1).andExpect(status().isNoContent());
        deletePost(author, post2).andExpect(status().isNoContent());

        assertThat(refCount(unpublished)).isEqualTo(2);
        assertThat(refCount(removed)).isEqualTo(2);
    }

    @Test
    void refCountAlreadyZeroDoesNotBlockDelete() throws Exception {
        long patternId = pattern(0);
        long postId = post(patternId);

        deletePost(author, postId).andExpect(status().isNoContent());

        assertThat(deleted(postId)).isEqualTo(1);
        assertThat(refCount(patternId)).isZero();
    }

    @Test
    void repeatedDeleteIsNotFoundAndReleasesOnlyOnce() throws Exception {
        long patternId = pattern(3);
        long postId = post(patternId);
        deletePost(author, postId).andExpect(status().isNoContent());

        deletePost(author, postId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));
        // 已删除的帖子对别人也是 404，不是 403
        deletePost(other, postId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));

        assertThat(refCount(patternId)).isEqualTo(2);
    }

    @Test
    void nonAuthorIsForbidden() throws Exception {
        long patternId = pattern(3);
        long postId = post(patternId);

        // 图纸是用户 2 的，但帖子不是：看的是帖子的作者
        deletePost(other, postId)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("POST_FORBIDDEN"));

        assertThat(deleted(postId)).isZero();
        assertThat(refCount(patternId)).isEqualTo(3);
    }

    @Test
    void unknownPostIsNotFoundAndAnonymousIsUnauthorized() throws Exception {
        deletePost(author, 999_999_999L)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("POST_NOT_FOUND"));

        long postId = post(null);
        mvc.perform(delete("/posts/{id}", postId)).andExpect(status().isUnauthorized());
        assertThat(deleted(postId)).isZero();
    }

    @Test
    void concurrentDeletesReleasePatternOnlyOnce() throws Exception {
        int threads = 8;
        long patternId = pattern(5);
        long postId = post(patternId);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return deletePost(author, postId).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                statuses.add(result.get());
            }
        } finally {
            pool.shutdownNow();
        }

        // 恰好一个成功，其余 404，没有 500
        assertThat(Collections.frequency(statuses, 204)).isEqualTo(1);
        assertThat(Collections.frequency(statuses, 404)).isEqualTo(threads - 1);
        assertThat(refCount(patternId)).isEqualTo(4);
    }

    @Test
    void deleteRollsBackWhenReleasingPatternFails() throws Exception {
        long patternId = pattern(3);
        long postId = post(patternId);
        doThrow(new IllegalStateException("模拟减引用失败")).when(patternRefService).removeReference(anyLong());

        deletePost(author, postId).andExpect(status().isInternalServerError());

        assertThat(deleted(postId)).isZero();
        assertThat(refCount(patternId)).isEqualTo(3);
    }

    @Test
    void sqlConditionsGuardAuthorAndDeletedFlag() {
        long postId = post(null);

        assertThat(postMapper.softDelete(postId, 2)).isZero();   // 不是作者
        assertThat(postMapper.softDelete(postId, 1)).isEqualTo(1);
        assertThat(postMapper.softDelete(postId, 1)).isZero();   // 已删除
    }

    private ResultActions deletePost(String token, long postId) throws Exception {
        return mvc.perform(delete("/posts/{id}", postId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private int deleted(long postId) {
        return jdbc.queryForObject("SELECT deleted FROM post WHERE id = ?", Integer.class, postId);
    }

    private int refCount(long patternId) {
        return PostCreateIntegrationTest.refCount(jdbc, patternId);
    }

    /** 用户 2 的已发布图纸，指定被引用数。 */
    private long pattern(int refCount) {
        long id = PostCreateIntegrationTest.pattern(jdbc, "delete", 2, 1, false);
        jdbc.update("UPDATE pattern SET ref_count = ? WHERE id = ?", refCount, id);
        return id;
    }

    /** 用户 1 的晒成品帖。 */
    private long post(Long patternId) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO post (user_id, type, pattern_id, title) VALUES (1, 2, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setObject(1, patternId);
            ps.setString(2, PostCreateIntegrationTest.TITLE_PREFIX + "delete");
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
