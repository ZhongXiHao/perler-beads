package com.cshlands.perler_beads.api.pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * PatternRefService：帖子里的图纸卡片（getRefsByIds）和被引用数（addReference、removeReference）。
 * <p>
 * 只用到 pattern 表，所以直接用 SQL 插入图纸（不需要 pattern_data），标题前缀 it-ref-，测试结束后删除。
 * 图纸作者是种子用户 1，用户 2 作为其他人。
 * <p>
 * addReference、removeReference 要求在调用方的事务里调用（成功时注册事务提交后的算分），
 * 测试用 {@link #add}、{@link #remove} 包一层事务，相当于一次发帖、删帖。
 * 它们会写真实的 rank:pattern:hot，清理时移除本测试的图纸。
 */
@SpringBootTest
class PatternRefServiceIntegrationTest {

    private static final String TITLE_PREFIX = "it-ref-";
    private static final long AUTHOR = 1L;
    private static final long OTHER = 2L;

    @Autowired
    private PatternRefService service;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private StringRedisTemplate redis;

    private long published;
    private long draft;
    private long offShelf;
    private long deleted;

    @BeforeEach
    void createPatterns() {
        published = insert("published", PatternStatus.PUBLISHED, false);
        draft = insert("draft", PatternStatus.DRAFT, false);
        offShelf = insert("offshelf", PatternStatus.OFF_SHELF, false);
        deleted = insert("deleted", PatternStatus.PUBLISHED, true);
    }

    @AfterEach
    void cleanUp() {
        cleanUp(jdbc, redis, TITLE_PREFIX);
    }

    /** 删除标题前缀为 prefix 的图纸，先把它们从热门图纸榜移除（引用、收藏、删帖都会写榜单）。 */
    static void cleanUp(JdbcTemplate jdbc, StringRedisTemplate redis, String prefix) {
        Object[] ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", String.class, prefix + "%")
                .toArray();
        if (ids.length > 0) {
            redis.opsForZSet().remove(PatternHotRank.HOT_RANK_KEY, ids);
        }
        jdbc.update("DELETE FROM pattern WHERE title LIKE ?", prefix + "%");
    }

    @Test
    void anonymousSeesOnlyPublished() {
        Map<Long, PatternRefVO> refs = service.getRefsByIds(allIds(), null);

        assertThat(refs.get(published).state()).isEqualTo(PatternRefState.VISIBLE);
        assertThat(refs.get(draft).state()).isEqualTo(PatternRefState.HIDDEN);
        assertThat(refs.get(offShelf).state()).isEqualTo(PatternRefState.HIDDEN);
        assertThat(refs.get(deleted).state()).isEqualTo(PatternRefState.DELETED);
    }

    @Test
    void authorSeesOwnDraftAndOffShelf() {
        Map<Long, PatternRefVO> refs = service.getRefsByIds(allIds(), AUTHOR);

        assertThat(refs.get(published).state()).isEqualTo(PatternRefState.VISIBLE);
        assertThat(refs.get(draft).state()).isEqualTo(PatternRefState.VISIBLE);
        assertThat(refs.get(offShelf).state()).isEqualTo(PatternRefState.VISIBLE);
        // 已删除的对作者也不可见，且要报 DELETED 而不是 HIDDEN
        assertThat(refs.get(deleted).state()).isEqualTo(PatternRefState.DELETED);
    }

    @Test
    void otherUserIsTreatedLikeAnonymous() {
        Map<Long, PatternRefVO> refs = service.getRefsByIds(allIds(), OTHER);

        assertThat(refs.get(published).state()).isEqualTo(PatternRefState.VISIBLE);
        assertThat(refs.get(draft).state()).isEqualTo(PatternRefState.HIDDEN);
        assertThat(refs.get(offShelf).state()).isEqualTo(PatternRefState.HIDDEN);
        assertThat(refs.get(deleted).state()).isEqualTo(PatternRefState.DELETED);
    }

    @Test
    void visibleRefCarriesCardFields() {
        PatternRefVO ref = service.getRefsByIds(List.of(published), null).get(published);

        assertThat(ref).isEqualTo(new PatternRefVO(published, PatternRefState.VISIBLE, TITLE_PREFIX + "published",
                3, 2, 5, 2, ""));
    }

    @Test
    void unavailableRefSerializesOnlyIdAndState() throws Exception {
        Map<Long, PatternRefVO> refs = service.getRefsByIds(List.of(draft, deleted), OTHER);

        assertThat(json.writeValueAsString(refs.get(draft)))
                .isEqualTo("{\"id\":" + draft + ",\"state\":\"HIDDEN\"}");
        assertThat(json.writeValueAsString(refs.get(deleted)))
                .isEqualTo("{\"id\":" + deleted + ",\"state\":\"DELETED\"}");
    }

    @Test
    void duplicateIdsAreMergedAndUnknownIdsLeftOut() {
        Map<Long, PatternRefVO> refs = service.getRefsByIds(List.of(published, published, draft, 999_999_999L), AUTHOR);

        assertThat(refs).containsOnlyKeys(published, draft);
    }

    @Test
    void emptyInputReturnsEmptyMap() {
        assertThat(service.getRefsByIds(Set.of(), AUTHOR)).isEmpty();
        assertThat(service.getRefsByIds(null, null)).isEmpty();
    }

    // ---------------------------------------------------------------- 被引用数

    @Test
    void addReferenceToPublishedPattern() {
        assertThat(add(published, null)).isTrue();
        assertThat(add(published, AUTHOR)).isTrue();

        assertThat(refCount(published)).isEqualTo(2);
    }

    @Test
    void addReferenceWithRequiredAuthorRejectsOthersPattern() {
        // 「发布图纸」类型只能引用自己的图纸
        assertThat(add(published, OTHER)).isFalse();

        assertThat(refCount(published)).isZero();
    }

    @Test
    void addReferenceRejectsUnpublishedDeletedAndUnknownPatterns() {
        // 作者本人也不能引用自己的草稿：要先发布
        assertThat(add(draft, AUTHOR)).isFalse();
        assertThat(add(offShelf, null)).isFalse();
        assertThat(add(deleted, null)).isFalse();
        assertThat(add(999_999_999L, null)).isFalse();

        assertThat(refCount(draft)).isZero();
        assertThat(refCount(offShelf)).isZero();
        assertThat(refCount(deleted)).isZero();
    }

    @Test
    void addReferenceJoinsCallersTransaction() {
        // 发帖时插入帖子失败，ref_count 要一起回滚：addReference 不能自己开事务（REQUIRES_NEW）
        try {
            tx.executeWithoutResult(status -> {
                assertThat(service.addReference(published, null)).isTrue();
                throw new IllegalStateException("模拟插入帖子失败");
            });
        } catch (IllegalStateException expected) {
            // 预期的回滚
        }

        assertThat(refCount(published)).isZero();
    }

    @Test
    void concurrentAddReferencesAreAllCounted() throws Exception {
        // ref_count = ref_count + 1 由 MySQL 按当前值计算，同时引用不会丢失更新
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return add(published, null);
                }));
            }
            start.countDown();
            for (Future<Boolean> result : results) {
                assertThat(result.get()).isTrue();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(refCount(published)).isEqualTo(threads);
    }

    @Test
    void removeReferenceIgnoresPatternStatus() {
        // 图纸被撤回、删除后，删除引用它的帖子仍要减计数，否则 ref_count 永久偏大
        jdbc.update("UPDATE pattern SET ref_count = 3 WHERE id IN (?, ?, ?)", draft, offShelf, deleted);

        remove(draft);
        remove(offShelf);
        remove(deleted);

        assertThat(refCount(draft)).isEqualTo(2);
        assertThat(refCount(offShelf)).isEqualTo(2);
        assertThat(refCount(deleted)).isEqualTo(2);
    }

    @Test
    void removeReferenceStopsAtZero() {
        // UNSIGNED 列在 0 时再减 1 会报 out of range，SQL 里的 ref_count > 0 挡住它
        remove(published);

        assertThat(refCount(published)).isZero();
    }

    @Test
    void addReferenceOutsideTransactionFails() {
        // 约定是在发帖的事务里调用；没有事务时注册不了提交后的算分，直接报错，而不是悄悄不更新榜单
        assertThatThrownBy(() -> service.addReference(published, null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void referenceCountChangesKeepUpdateTime() {
        // update_time 只表示内容或状态最近一次修改；被引用不算，否则作者的「我的图纸」顺序会被别人发帖打乱
        String old = "2020-01-01 00:00:00";
        jdbc.update("UPDATE pattern SET update_time = ? WHERE id = ?", old, published);

        add(published, null);
        assertThat(refCount(published)).isEqualTo(1);
        assertThat(updateTime(published)).isEqualTo(old);

        remove(published);
        assertThat(refCount(published)).isZero();
        assertThat(updateTime(published)).isEqualTo(old);
    }

    // ---------------------------------------------------------------- 热门图纸榜

    @Test
    void referenceUpdatesHotScoreAfterCommit() {
        add(published, null);

        // 热度 = 0 个收藏 + 2 × 1 次引用
        assertThat(score(published)).isEqualTo(expectedScore(published, 2));
    }

    @Test
    void rolledBackReferenceDoesNotTouchHotRank() {
        try {
            tx.executeWithoutResult(status -> {
                assertThat(service.addReference(published, null)).isTrue();
                throw new IllegalStateException("模拟插入帖子失败");
            });
        } catch (IllegalStateException expected) {
            // 预期的回滚
        }

        assertThat(score(published)).isNull();
    }

    @Test
    void removingReferenceOfUnpublishedPatternTakesItOffTheBoard() {
        // 引用之后图纸被撤回；撤回本该移出榜单，这里模拟它还残留在榜上，删帖后的算分要把它移除而不是写回去
        add(published, null);
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.DRAFT.code(), published);
        assertThat(score(published)).isNotNull();

        remove(published);

        assertThat(score(published)).isNull();
        // 草稿不在榜上时，删帖也不能把它加回去
        jdbc.update("UPDATE pattern SET ref_count = 1 WHERE id = ?", published);
        remove(published);
        assertThat(score(published)).isNull();
    }

    @Test
    void removingReferenceOfDeletedPatternDoesNotAddIt() {
        jdbc.update("UPDATE pattern SET ref_count = 1 WHERE id = ?", deleted);

        remove(deleted);

        assertThat(score(deleted)).isNull();
    }

    @Test
    void scoreUsesFirstPublishTimeInsteadOfCreateTime() {
        // 草稿创建于 2020 年、2026 年才第一次发布：时间项按发布时间算
        jdbc.update("UPDATE pattern SET create_time = '2020-01-01 00:00:00', publish_time = '2026-01-01 00:00:00' WHERE id = ?",
                published);

        add(published, null);

        double expected = Math.log10(2 + 1) + Instant.parse("2026-01-01T00:00:00Z").getEpochSecond() / 45000.0;
        assertThat(score(published)).isCloseTo(expected, within(1e-9));
    }

    private boolean add(long patternId, Long requiredAuthorId) {
        return Boolean.TRUE.equals(tx.execute(status -> service.addReference(patternId, requiredAuthorId)));
    }

    private void remove(long patternId) {
        tx.executeWithoutResult(status -> service.removeReference(patternId));
    }

    private Double score(long patternId) {
        return redis.opsForZSet().score(PatternHotRank.HOT_RANK_KEY, String.valueOf(patternId));
    }

    /** 没有 publish_time 的图纸（直接用 SQL 插入的）按 create_time 算。 */
    private double expectedScore(long patternId, long heat) {
        long createSeconds = jdbc.queryForObject("SELECT UNIX_TIMESTAMP(create_time) FROM pattern WHERE id = ?",
                Long.class, patternId);
        return Math.log10(heat + 1) + createSeconds / 45000.0;
    }

    /** 按字符串比较：JDBC 按 UTC 读 DATETIME，和按本机时区解释的 Timestamp 比较会差 8 小时。 */
    private String updateTime(long patternId) {
        return jdbc.queryForObject("SELECT CAST(update_time AS CHAR) FROM pattern WHERE id = ?", String.class, patternId);
    }

    private int refCount(long patternId) {
        return jdbc.queryForObject("SELECT ref_count FROM pattern WHERE id = ?", Integer.class, patternId);
    }

    private List<Long> allIds() {
        return List.of(published, draft, offShelf, deleted);
    }

    /** 3×2 的图纸，5 颗豆、2 种颜色；用 KeyHolder 取自增 id（连接池里的连接不固定，不能用 LAST_INSERT_ID()）。 */
    private long insert(String name, PatternStatus status, boolean isDeleted) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, deleted) "
                            + "VALUES (?, ?, 3, 2, 'MARD', 5, 2, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, AUTHOR);
            ps.setString(2, TITLE_PREFIX + name);
            ps.setInt(3, status.code());
            ps.setInt(4, isDeleted ? 1 : 0);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
