package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /patterns/hot 和启动时的榜单重建（{@link PatternHotRank#rebuildIfMissing}）。
 * <p>
 * 图纸直接用 SQL 插入（标题前缀 it-hotlist-），作者是种子用户 1。查询的用例直接 ZADD 很大的分数（1e9 起），
 * 保证本测试的图纸排在库里已有图纸的前面。重建的用例会 DEL 真实的 rank:pattern:hot 再重建，
 * 重建结果就是库里的真实状态；清理时只移除本测试的图纸。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternHotListIntegrationTest {

    private static final String TITLE_PREFIX = "it-hotlist-";
    private static final String KEY = PatternHotRank.HOT_RANK_KEY;
    private static final long MISSING_ID = 999_999_999L;
    private static final double TOP = 1e9;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PatternMapper patternMapper;
    @Autowired
    private PatternHotRank hotRank;
    @MockitoSpyBean
    private StringRedisTemplate redis;

    private final List<String> tokens = new ArrayList<>();

    @BeforeEach
    void setUp() {
        tokens.clear();
    }

    @AfterEach
    void cleanUp() {
        reset(redis);
        jdbc.update("DELETE FROM favorite WHERE pattern_id IN (SELECT id FROM pattern WHERE title LIKE ?)",
                TITLE_PREFIX + "%");
        PatternRefServiceIntegrationTest.cleanUp(jdbc, redis, TITLE_PREFIX);
        redis.opsForZSet().remove(KEY, String.valueOf(MISSING_ID));
        tokens.forEach(sessions::remove);
    }

    // ---------------------------------------------------------------- GET /patterns/hot

    @Test
    void listsByScoreDescWithListFieldsForAnonymous() throws Exception {
        long a = insert("a", PatternStatus.PUBLISHED, false);
        long b = insert("b", PatternStatus.PUBLISHED, false);
        long c = insert("c", PatternStatus.PUBLISHED, false);
        // 分数顺序和 id 顺序不同：b > c > a
        rank(b, TOP + 3);
        rank(c, TOP + 2);
        rank(a, TOP + 1);

        hot(null, null, 3)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(b))
                .andExpect(jsonPath("$.items[1].id").value(c))
                .andExpect(jsonPath("$.items[2].id").value(a))
                .andExpect(jsonPath("$.items[0].title").value(TITLE_PREFIX + "b"))
                .andExpect(jsonPath("$.items[0].beadCount").value(5))
                .andExpect(jsonPath("$.items[0].author.id").value(1))
                .andExpect(jsonPath("$.items[0].favorited").value(false))
                .andExpect(jsonPath("$.items[0].status").doesNotExist())
                .andExpect(jsonPath("$.total").value(zcard()));
    }

    @Test
    void filtersOutResidueButKeepsItInTotal() throws Exception {
        long published = insert("published", PatternStatus.PUBLISHED, false);
        long draft = insert("draft", PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);
        long deleted = insert("deleted", PatternStatus.PUBLISHED, true);
        // 残留的分数都更高：没过滤的话会排在前面
        rank(draft, TOP + 5);
        rank(offShelf, TOP + 4);
        rank(deleted, TOP + 3);
        rank(MISSING_ID, TOP + 2);
        rank(published, TOP + 1);

        hot(null, null, 5)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(published))
                .andExpect(jsonPath("$.items[?(@.id == " + draft + ")]").isEmpty())
                .andExpect(jsonPath("$.items[?(@.id == " + offShelf + ")]").isEmpty())
                .andExpect(jsonPath("$.items[?(@.id == " + deleted + ")]").isEmpty())
                // total 是 ZCARD，残留也算在内，文档里接受
                .andExpect(jsonPath("$.total").value(zcard()));
    }

    @Test
    void favoritedFollowsViewer() throws Exception {
        long liked = insert("liked", PatternStatus.PUBLISHED, false);
        long other = insert("other", PatternStatus.PUBLISHED, false);
        rank(liked, TOP + 2);
        rank(other, TOP + 1);
        jdbc.update("INSERT INTO favorite (user_id, pattern_id) VALUES (2, ?)", liked);

        hot(login(2), null, 2)
                .andExpect(jsonPath("$.items[0].id").value(liked))
                .andExpect(jsonPath("$.items[0].favorited").value(true))
                .andExpect(jsonPath("$.items[1].favorited").value(false));
        hot(login(3), null, 2)
                .andExpect(jsonPath("$.items[0].favorited").value(false));
        hot(null, null, 2)
                .andExpect(jsonPath("$.items[0].favorited").value(false));
    }

    @Test
    void paginates() throws Exception {
        long first = insert("p1", PatternStatus.PUBLISHED, false);
        long second = insert("p2", PatternStatus.PUBLISHED, false);
        long third = insert("p3", PatternStatus.PUBLISHED, false);
        rank(first, TOP + 3);
        rank(second, TOP + 2);
        rank(third, TOP + 1);

        hot(null, 1, 2)
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(first))
                .andExpect(jsonPath("$.items[1].id").value(second));
        hot(null, 2, 2)
                .andExpect(jsonPath("$.items[0].id").value(third));
    }

    @Test
    void pageOutOfRangeIsEmpty() throws Exception {
        long id = insert("far", PatternStatus.PUBLISHED, false);
        rank(id, TOP);

        hot(login(2), 100_000, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.total").value(zcard()));
    }

    // ---------------------------------------------------------------- 重建

    @Test
    void rebuildsFromPublishedPatternsWhenKeyIsMissing() {
        long published = insert("r-published", PatternStatus.PUBLISHED, false);
        jdbc.update("UPDATE pattern SET favorites = 4, ref_count = 3 WHERE id = ?", published);
        long draft = insert("r-draft", PatternStatus.DRAFT, false);
        long offShelf = insert("r-offshelf", PatternStatus.OFF_SHELF, false);
        long deleted = insert("r-deleted", PatternStatus.PUBLISHED, true);
        redis.delete(KEY);

        assertThat(hotRank.rebuildIfMissing()).isTrue();

        assertThat(score(published))
                .isCloseTo(PatternHotRank.calculateScore(patternMapper.selectPatternById(published)), within(1e-9));
        assertThat(score(draft)).isNull();
        assertThat(score(offShelf)).isNull();
        assertThat(score(deleted)).isNull();
    }

    @Test
    void doesNotRebuildWhenKeyExists() {
        long ranked = insert("k-ranked", PatternStatus.PUBLISHED, false);
        long unranked = insert("k-unranked", PatternStatus.PUBLISHED, false);
        rank(ranked, 1.0);   // key 一定存在

        assertThat(hotRank.rebuildIfMissing()).isFalse();

        assertThat(score(ranked)).isEqualTo(1.0);   // 没被重算
        assertThat(score(unranked)).isNull();
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)   // 分批的游标不前进时会死循环
    void rebuildScansAllBatchesAndKeepsTopMaxSize() {
        // MAX_SIZE + 1 张，跨三批；发布时间从 2000 年开始逐分钟递增，越早分数越低，库里已有的图纸都比它们新
        int count = PatternHotRank.MAX_SIZE + 1;
        Instant base = Instant.parse("2000-01-01T00:00:00Z");
        jdbc.batchUpdate("INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, "
                        + "publish_time) VALUES (1, ?, 1, 1, 'MARD', 1, 1, ?, ?)",
                java.util.stream.IntStream.range(0, count).mapToObj(i -> new Object[]{
                        TITLE_PREFIX + "bulk-" + i, PatternStatus.PUBLISHED.code(),
                        Timestamp.from(base.plus(i, ChronoUnit.MINUTES))}).toList());
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ? ORDER BY id", Long.class,
                TITLE_PREFIX + "bulk-%");
        long otherPublished = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pattern WHERE status = 1 AND deleted = 0 AND title NOT LIKE ?", Long.class,
                TITLE_PREFIX + "%");
        redis.delete(KEY);

        assertThat(hotRank.rebuildIfMissing()).isTrue();

        assertThat(zcard()).isEqualTo(PatternHotRank.MAX_SIZE);
        // 裁掉的是分数最低的：本测试最早的 1 + otherPublished 张
        int trimmed = (int) (1 + otherPublished);
        assertThat(score(ids.get(trimmed - 1))).isNull();
        assertThat(score(ids.get(trimmed))).isNotNull();
        // 最后一批里的那张（id 最大、最新）也写进去了
        assertThat(score(ids.getLast())).isNotNull();
    }

    @Test
    void rebuildFailureIsOnlyLogged() {
        doThrow(new RedisConnectionFailureException("模拟 Redis 故障")).when(redis).hasKey(KEY);

        assertThat(hotRank.rebuildIfMissing()).isFalse();   // 不抛异常，启动不会失败
    }

    // ---------------------------------------------------------------- 工具

    private ResultActions hot(String token, Integer page, Integer size) throws Exception {
        MockHttpServletRequestBuilder request = get("/patterns/hot");
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        if (page != null) {
            request.param("page", page.toString());
        }
        if (size != null) {
            request.param("size", size.toString());
        }
        return mvc.perform(request);
    }

    private String login(long userId) {
        String token = sessions.create(new LoginUser(userId, "用户" + userId, "", LoginUser.ROLE_USER));
        tokens.add(token);
        return token;
    }

    private void rank(long id, double score) {
        redis.opsForZSet().add(KEY, String.valueOf(id), score);
    }

    private Double score(long id) {
        return redis.opsForZSet().score(KEY, String.valueOf(id));
    }

    private long zcard() {
        Long size = redis.opsForZSet().zCard(KEY);
        return size == null ? 0 : size;
    }

    /** 3×2、5 颗豆的图纸；已发布、平台下架的写入 publish_time。 */
    private long insert(String name, PatternStatus status, boolean isDeleted) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, "
                            + "publish_time, deleted) VALUES (1, ?, 3, 2, 'MARD', 5, 2, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, TITLE_PREFIX + name);
            ps.setInt(2, status.code());
            ps.setString(3, status == PatternStatus.DRAFT ? null : "2026-06-01 00:00:00");
            ps.setInt(4, isDeleted ? 1 : 0);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
