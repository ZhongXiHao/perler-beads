package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * PUT / DELETE /patterns/{id}/favorite，以及收藏、取消收藏、删除图纸对热门图纸榜的影响。
 * <p>
 * 收藏只用到 pattern 表，图纸直接用 SQL 插入（标题前缀 it-fav-），作者是种子用户 1，用户 2 作为收藏者。
 * 已发布的图纸写明 publish_time，热门分数按它算。会写真实的 rank:pattern:hot，清理时移除本测试的图纸。
 * FavoriteMapper、StringRedisTemplate 用 spy：默认走真实逻辑，只有模拟并发撤回和 Redis 故障的用例改它们的行为。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternFavoriteIntegrationTest {

    private static final String TITLE_PREFIX = "it-fav-";
    private static final long AUTHOR = 1L;
    private static final long OTHER = 2L;
    private static final String PUBLISH_TIME = "2026-06-01 00:00:00";
    private static final String OLD_UPDATE_TIME = "2020-01-01 00:00:00";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoSpyBean
    private StringRedisTemplate redis;
    @MockitoSpyBean
    private FavoriteMapper favoriteMapper;
    @Autowired
    private PatternMapper patternMapper;

    private final List<String> tokens = new ArrayList<>();
    private String authorToken;
    private String otherToken;
    private long published;

    @BeforeEach
    void setUp() {
        authorToken = login(AUTHOR);
        otherToken = login(OTHER);
        published = insert("published", PatternStatus.PUBLISHED, false);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM favorite WHERE pattern_id IN (SELECT id FROM pattern WHERE title LIKE ?)",
                TITLE_PREFIX + "%");
        PatternRefServiceIntegrationTest.cleanUp(jdbc, redis, TITLE_PREFIX);
        tokens.forEach(sessions::remove);
    }

    // ---------------------------------------------------------------- 收藏

    @Test
    void favoriteOthersPublishedPattern() throws Exception {
        favorite(otherToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(true))
                .andExpect(jsonPath("$.favorites").value(1));   // UPDATE 之后重新查，不是旧值

        assertThat(favorites(published)).isEqualTo(1);
        assertThat(favoriteRows(OTHER, published)).isEqualTo(1);
    }

    @Test
    void favoriteIsIdempotent() throws Exception {
        favorite(otherToken, published).andExpect(status().isOk());

        favorite(otherToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(true))
                .andExpect(jsonPath("$.favorites").value(1));

        assertThat(favorites(published)).isEqualTo(1);
        assertThat(favoriteRows(OTHER, published)).isEqualTo(1);
    }

    @Test
    void authorCanFavoriteOwnPublishedPattern() throws Exception {
        favorite(authorToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites").value(1));
    }

    @Test
    void authorCannotFavoriteOwnDraftOrOffShelf() throws Exception {
        long draft = insert("draft", PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);

        for (long id : new long[]{draft, offShelf}) {
            favorite(authorToken, id)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("PATTERN_STATUS_INVALID"))
                    .andExpect(jsonPath("$.detail").value("只能收藏已发布的图纸"));
            assertThat(favorites(id)).isZero();
            assertThat(favoriteRows(AUTHOR, id)).isZero();
        }
    }

    @Test
    void invisiblePatternsAreNotFound() throws Exception {
        long draft = insert("draft", PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);
        long deleted = insert("deleted", PatternStatus.PUBLISHED, true);

        // 别人的草稿、平台下架和已删除的图纸，和 GET 一样是 404，不暴露是否存在
        for (long id : new long[]{draft, offShelf, deleted, 999_999_999L}) {
            favorite(otherToken, id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
        }
        // 自己的图纸删除后也是 404
        favorite(authorToken, deleted).andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM favorite WHERE pattern_id IN (?, ?, ?, ?)", Integer.class,
                draft, offShelf, deleted, 999_999_999L)).isZero();
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(put("/patterns/{id}/favorite", published)).andExpect(status().isUnauthorized());
    }

    @Test
    void patternUnpublishedAfterCheckRollsBackTheFavoriteRow() throws Exception {
        // 检查通过、插入收藏之后，图纸刚被撤回：加计数的 UPDATE 带「已发布」条件，影响 0 行，插入的收藏要一起回滚
        doAnswer(invocation -> {
            // Mapper 是接口的代理，spy 调不了真实方法：用 JdbcTemplate 执行同样的插入，它和 MyBatis 用的是同一个事务的连接
            int inserted = jdbc.update("INSERT IGNORE INTO favorite (user_id, pattern_id) VALUES (?, ?)",
                    invocation.<Long>getArgument(0), invocation.<Long>getArgument(1));
            // 另一个线程（另一个连接、自动提交）撤回图纸：收藏事务此时只锁了 favorite 的行，没锁图纸，不会等待
            CompletableFuture.runAsync(() -> jdbc.update("UPDATE pattern SET status = ? WHERE id = ?",
                    PatternStatus.DRAFT.code(), published)).get();
            return inserted;
        }).when(favoriteMapper).insertFavorite(any(), any());

        favorite(otherToken, published)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));

        assertThat(favoriteRows(OTHER, published)).isZero();
        assertThat(favorites(published)).isZero();
        assertThat(score(published)).isNull();
    }

    @Test
    void incrementFavoritesSqlRequiresPublishedAndNotDeleted() {
        // 上面的用例里，方法末尾重新查图纸时的 requireVisible 也会挡住别人的草稿；这里单独验证 SQL 条件本身
        long draft = insert("draft", PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);
        long deleted = insert("deleted", PatternStatus.PUBLISHED, true);

        assertThat(patternMapper.incrementFavorites(draft, PatternStatus.PUBLISHED)).isZero();
        assertThat(patternMapper.incrementFavorites(offShelf, PatternStatus.PUBLISHED)).isZero();
        assertThat(patternMapper.incrementFavorites(deleted, PatternStatus.PUBLISHED)).isZero();
        assertThat(patternMapper.incrementFavorites(published, PatternStatus.PUBLISHED)).isOne();

        assertThat(favorites(draft) + favorites(offShelf) + favorites(deleted)).isZero();
    }

    @Test
    void concurrentFavoritesBySameUserCountOnce() throws Exception {
        // 主键挡住重复插入：只有一个请求 INSERT IGNORE 影响 1 行，其余等它提交后影响 0 行，全部 200
        List<Integer> statuses = runConcurrently(8, i -> otherToken, false);

        assertThat(statuses).containsOnly(200);
        assertThat(favorites(published)).isEqualTo(1);
        assertThat(favoriteRows(OTHER, published)).isEqualTo(1);
    }

    @Test
    void concurrentFavoritesByDifferentUsersAreAllCounted() throws Exception {
        // 种子用户 1~6；favorites = favorites + 1 由 MySQL 按当前值计算，不会丢失更新
        List<String> users = new ArrayList<>();
        for (long id = 1; id <= 6; id++) {
            users.add(login(id));
        }

        List<Integer> statuses = runConcurrently(users.size(), users::get, false);

        assertThat(statuses).containsOnly(200);
        assertThat(favorites(published)).isEqualTo(6);
    }

    // ---------------------------------------------------------------- 取消收藏

    @Test
    void unfavoriteRemovesOnlyOwnRowAndReturnsNewCount() throws Exception {
        favorite(authorToken, published).andExpect(status().isOk());
        favorite(otherToken, published).andExpect(status().isOk());

        unfavorite(otherToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(false))
                .andExpect(jsonPath("$.favorites").value(1));   // 减过之后的计数，不是减之前查到的 2

        assertThat(favoriteRows(OTHER, published)).isZero();
        // 只删自己的收藏：DELETE 漏了 user_id 条件时，作者的收藏也会被删掉
        assertThat(favoriteRows(AUTHOR, published)).isEqualTo(1);
        assertThat(favorites(published)).isEqualTo(1);
    }

    @Test
    void unfavoriteIsIdempotent() throws Exception {
        favorite(authorToken, published).andExpect(status().isOk());

        // 没收藏过：看得到就返回当前状态，计数不变
        unfavorite(otherToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(false))
                .andExpect(jsonPath("$.favorites").value(1));

        unfavorite(authorToken, published).andExpect(status().isOk());
        unfavorite(authorToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites").value(0));

        assertThat(favorites(published)).isZero();
    }

    @Test
    void unfavoriteIgnoresPatternStatus() throws Exception {
        // 收藏之后图纸被撤回、平台下架或删除：收藏过的人仍然能取消，计数照样减
        long unpublished = insert("unpublished", PatternStatus.PUBLISHED, false);
        long offShelf = insert("offshelf2", PatternStatus.PUBLISHED, false);
        long deleted = insert("deleted2", PatternStatus.PUBLISHED, false);
        for (long id : new long[]{unpublished, offShelf, deleted}) {
            favorite(otherToken, id).andExpect(status().isOk());
        }
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.DRAFT.code(), unpublished);
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.OFF_SHELF.code(), offShelf);
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", deleted);

        for (long id : new long[]{unpublished, offShelf, deleted}) {
            unfavorite(otherToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.favorited").value(false))
                    .andExpect(jsonPath("$.favorites").value(0));
            assertThat(favoriteRows(OTHER, id)).isZero();
            assertThat(favorites(id)).isZero();
        }
    }

    @Test
    void unfavoriteStillWorksWhenCountIsAlreadyZero() throws Exception {
        // 计数和收藏表对不上（已经是 0）：照常删掉收藏，不能回滚，否则这条收藏永远删不掉
        favorite(otherToken, published).andExpect(status().isOk());
        jdbc.update("UPDATE pattern SET favorites = 0 WHERE id = ?", published);

        unfavorite(otherToken, published)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorites").value(0));

        assertThat(favoriteRows(OTHER, published)).isZero();
        assertThat(favorites(published)).isZero();
    }

    @Test
    void unfavoriteInvisiblePatternWithoutFavoriteIsNotFound() throws Exception {
        long draft = insert("draft", PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);
        long deleted = insert("deleted", PatternStatus.PUBLISHED, true);

        // 没收藏过的人不能借取消收藏探测别人的草稿；不存在的 id 是 404 而不是 500
        for (long id : new long[]{draft, offShelf, deleted, 999_999_999L}) {
            unfavorite(otherToken, id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
        }
        // 作者看得到自己的草稿，没收藏过时幂等返回
        unfavorite(authorToken, draft)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.favorited").value(false));
    }

    @Test
    void unfavoriteRequiresLogin() throws Exception {
        mvc.perform(delete("/patterns/{id}/favorite", published)).andExpect(status().isUnauthorized());
    }

    @Test
    void concurrentUnfavoritesBySameUserCountOnce() throws Exception {
        // 只有一个请求 DELETE 影响 1 行，计数只减一次；作者的收藏不受影响
        favorite(authorToken, published).andExpect(status().isOk());
        favorite(otherToken, published).andExpect(status().isOk());

        List<Integer> statuses = runConcurrently(8, i -> otherToken, true);

        assertThat(statuses).containsOnly(200);
        assertThat(favorites(published)).isEqualTo(1);
        assertThat(favoriteRows(AUTHOR, published)).isEqualTo(1);
    }

    @Test
    void unfavoriteUpdatesHotScore() throws Exception {
        favorite(authorToken, published).andExpect(status().isOk());
        favorite(otherToken, published).andExpect(status().isOk());
        assertThat(score(published)).isCloseTo(expectedScore(2), within(1e-9));

        unfavorite(otherToken, published).andExpect(status().isOk());

        assertThat(score(published)).isCloseTo(expectedScore(1), within(1e-9));
    }

    @Test
    void unfavoriteOfUnpublishedPatternDoesNotPutItBackOnTheBoard() throws Exception {
        // 撤回本该移出榜单（待做），这里手动移出；取消收藏后的算分不能把草稿写回去
        favorite(otherToken, published).andExpect(status().isOk());
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.DRAFT.code(), published);
        redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, String.valueOf(published));

        unfavorite(otherToken, published).andExpect(status().isOk());

        assertThat(score(published)).isNull();
    }

    @Test
    void favoriteAndUnfavoriteKeepUpdateTime() throws Exception {
        // update_time 是 ON UPDATE CURRENT_TIMESTAMP，计数的 UPDATE 不写 update_time = update_time 就会被刷新
        jdbc.update("UPDATE pattern SET update_time = ? WHERE id = ?", OLD_UPDATE_TIME, published);

        favorite(otherToken, published).andExpect(status().isOk());
        assertThat(favorites(published)).isEqualTo(1);
        assertThat(updateTime(published)).isEqualTo(OLD_UPDATE_TIME);

        unfavorite(otherToken, published).andExpect(status().isOk());
        assertThat(favorites(published)).isZero();
        assertThat(updateTime(published)).isEqualTo(OLD_UPDATE_TIME);
    }

    // ---------------------------------------------------------------- 热门图纸榜

    @Test
    void favoriteUpdatesHotScoreWithPublishTime() throws Exception {
        favorite(otherToken, published).andExpect(status().isOk());
        assertThat(score(published)).isCloseTo(expectedScore(1), within(1e-9));

        favorite(authorToken, published).andExpect(status().isOk());
        assertThat(score(published)).isCloseTo(expectedScore(2), within(1e-9));
    }

    @Test
    void repeatedFavoriteDoesNotRewriteScore() throws Exception {
        favorite(otherToken, published).andExpect(status().isOk());
        // 手动改掉分数：重复收藏没有改计数，不应重新算分
        redis.opsForZSet().add(PatternHotRank.HOT_RANK_KEY, String.valueOf(published), 1.0);

        favorite(otherToken, published).andExpect(status().isOk());

        assertThat(score(published)).isEqualTo(1.0);
    }

    @Test
    void deletingPatternTakesItOffTheBoard() throws Exception {
        favorite(otherToken, published).andExpect(status().isOk());
        assertThat(score(published)).isNotNull();

        mvc.perform(delete("/patterns/{id}", published).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                .andExpect(status().isNoContent());

        assertThat(score(published)).isNull();
    }

    @Test
    void redisFailureDoesNotFailFavoriteOrDelete() throws Exception {
        doThrow(new RedisConnectionFailureException("模拟 Redis 不可用")).when(redis).opsForZSet();
        try {
            favorite(otherToken, published).andExpect(status().isOk());
            assertThat(favorites(published)).isEqualTo(1);

            // 删除没有事务，软删除已经提交，写榜单失败也必须返回 204（之前是 500，图纸却已经删了）
            mvc.perform(delete("/patterns/{id}", published).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken))
                    .andExpect(status().isNoContent());
            assertThat(jdbc.queryForObject("SELECT deleted FROM pattern WHERE id = ?", Integer.class, published))
                    .isEqualTo(1);
        } finally {
            reset(redis);   // 清理时还要用 ZSET
        }
    }

    // ---------------------------------------------------------------- 工具方法

    private ResultActions favorite(String token, long patternId) throws Exception {
        return mvc.perform(put("/patterns/{id}/favorite", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions unfavorite(String token, long patternId) throws Exception {
        return mvc.perform(delete("/patterns/{id}/favorite", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    /** threads 个线程同时收藏（unfavorite 为 true 时同时取消收藏）published，返回各自的状态码。 */
    private List<Integer> runConcurrently(int threads, java.util.function.IntFunction<String> tokenOf,
                                          boolean unfavorite) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String token = tokenOf.apply(i);
                futures.add(pool.submit(() -> {
                    start.await();
                    ResultActions result = unfavorite ? unfavorite(token, published) : favorite(token, published);
                    return result.andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    private String login(long userId) {
        String token = sessions.create(new LoginUser(userId, "用户" + userId, "", LoginUser.ROLE_USER));
        tokens.add(token);
        return token;
    }

    private int favorites(long patternId) {
        return jdbc.queryForObject("SELECT favorites FROM pattern WHERE id = ?", Integer.class, patternId);
    }

    /** 按字符串比较：JDBC 按 UTC 读 DATETIME，和按本机时区解释的 Timestamp 比较会差 8 小时。 */
    private String updateTime(long patternId) {
        return jdbc.queryForObject("SELECT CAST(update_time AS CHAR) FROM pattern WHERE id = ?", String.class, patternId);
    }

    private int favoriteRows(long userId, long patternId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM favorite WHERE user_id = ? AND pattern_id = ?",
                Integer.class, userId, patternId);
    }

    private Double score(long patternId) {
        return redis.opsForZSet().score(PatternHotRank.HOT_RANK_KEY, String.valueOf(patternId));
    }

    /** 没有引用时热度就是收藏数，时间项按 publish_time。 */
    private static double expectedScore(long favorites) {
        long publishSeconds = Instant.parse("2026-06-01T00:00:00Z").getEpochSecond();
        return Math.log10(favorites + 1) + publishSeconds / 45000.0;
    }

    /** 3×2 的图纸；已发布的写入 publish_time。用 KeyHolder 取自增 id。 */
    private long insert(String name, PatternStatus status, boolean isDeleted) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, "
                            + "publish_time, deleted) VALUES (?, ?, 3, 2, 'MARD', 5, 2, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, AUTHOR);
            ps.setString(2, TITLE_PREFIX + name);
            ps.setInt(3, status.code());
            ps.setString(4, status == PatternStatus.DRAFT ? null : PUBLISH_TIME);
            ps.setInt(5, isDeleted ? 1 : 0);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
