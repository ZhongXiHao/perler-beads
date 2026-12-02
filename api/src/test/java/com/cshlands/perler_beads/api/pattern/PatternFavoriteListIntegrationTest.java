package com.cshlands.perler_beads.api.pattern;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/**
 * GET /patterns/favorites。
 * <p>
 * 图纸和收藏行都直接用 SQL 插入（标题前缀 it-favlist-），收藏时间写在 2099 年，保证排在收藏者已有收藏的前面；
 * total 按「测试前已有的数量 + 本测试插入的」断言，不假设库里没有别的收藏。
 * 作者是种子用户 1 和 3，用户 2 作为收藏者。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternFavoriteListIntegrationTest {

    private static final String TITLE_PREFIX = "it-favlist-";
    private static final long AUTHOR = 1L;
    private static final long VIEWER = 2L;
    private static final long ANOTHER_AUTHOR = 3L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;

    private final List<String> tokens = new ArrayList<>();
    private String viewerToken;
    private long baseline;

    @BeforeEach
    void setUp() {
        viewerToken = login(VIEWER);
        baseline = visibleFavoriteCount(VIEWER);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM favorite WHERE pattern_id IN (SELECT id FROM pattern WHERE title LIKE ?)",
                TITLE_PREFIX + "%");
        PatternRefServiceIntegrationTest.cleanUp(jdbc, redis, TITLE_PREFIX);
        tokens.forEach(sessions::remove);
    }

    @Test
    void listsNewestFavoriteFirstWithFullFieldsAndAuthor() throws Exception {
        long older = insert("older", AUTHOR, PatternStatus.PUBLISHED, false);
        long a = insert("a", AUTHOR, PatternStatus.PUBLISHED, false);
        long b = insert("b", ANOTHER_AUTHOR, PatternStatus.PUBLISHED, false);
        jdbc.update("UPDATE pattern SET favorites = 7, ref_count = 3 WHERE id = ?", b);
        addFavorite(VIEWER, older, "2099-01-01 00:00:00");
        addFavorite(VIEWER, a, "2099-01-01 00:00:05");
        addFavorite(VIEWER, b, "2099-01-01 00:00:05");   // 同一时间按 pattern_id 倒序，b 在 a 前面

        list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 3))
                .andExpect(jsonPath("$.items[0].id").value(b))
                .andExpect(jsonPath("$.items[1].id").value(a))
                .andExpect(jsonPath("$.items[2].id").value(older))
                .andExpect(jsonPath("$.items[0].state").value("VISIBLE"))
                .andExpect(jsonPath("$.items[0].title").value(TITLE_PREFIX + "b"))
                .andExpect(jsonPath("$.items[0].width").value(3))
                .andExpect(jsonPath("$.items[0].height").value(2))
                .andExpect(jsonPath("$.items[0].beadCount").value(5))
                .andExpect(jsonPath("$.items[0].colorCount").value(2))
                .andExpect(jsonPath("$.items[0].favorites").value(7))
                .andExpect(jsonPath("$.items[0].refCount").value(3))
                .andExpect(jsonPath("$.items[0].thumbnailUrl").value(""))
                .andExpect(jsonPath("$.items[0].author.id").value(ANOTHER_AUTHOR))
                .andExpect(jsonPath("$.items[1].author.id").value(AUTHOR))
                .andExpect(jsonPath("$.items[0].favoriteTime").value("2099-01-01T00:00:05Z"))
                .andExpect(jsonPath("$.items[0].favorited").doesNotExist());
    }

    @Test
    void deletedPatternsAreExcludedFromItemsAndTotal() throws Exception {
        long kept = insert("kept", AUTHOR, PatternStatus.PUBLISHED, false);
        long deleted = insert("deleted", AUTHOR, PatternStatus.PUBLISHED, true);
        addFavorite(VIEWER, kept, "2099-01-01 00:00:00");
        addFavorite(VIEWER, deleted, "2099-01-01 00:00:01");   // 更新，没过滤的话会排在第一个

        list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 1))
                .andExpect(jsonPath("$.items[0].id").value(kept));
    }

    @Test
    void othersUnpublishedPatternsAreHiddenWithOnlyIdStateAndTime() throws Exception {
        long published = insert("published", AUTHOR, PatternStatus.PUBLISHED, false);
        long draft = insert("draft", AUTHOR, PatternStatus.DRAFT, false);
        long offShelf = insert("offshelf", AUTHOR, PatternStatus.OFF_SHELF, false);
        // 同一个作者既有看得到的、又有看不到的：不能因为查到了作者就把草稿当成可见
        addFavorite(VIEWER, published, "2099-01-01 00:00:00");
        addFavorite(VIEWER, draft, "2099-01-01 00:00:02");
        addFavorite(VIEWER, offShelf, "2099-01-01 00:00:01");

        ResultActions result = list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 3))
                .andExpect(jsonPath("$.items[0].id").value(draft))
                .andExpect(jsonPath("$.items[1].id").value(offShelf))
                .andExpect(jsonPath("$.items[2].id").value(published))
                .andExpect(jsonPath("$.items[2].state").value("VISIBLE"))
                .andExpect(jsonPath("$.items[0].favoriteTime").value("2099-01-01T00:00:02Z"));
        for (int i = 0; i < 2; i++) {
            String item = "$.items[" + i + "]";
            result.andExpect(jsonPath(item + ".state").value("HIDDEN"))
                    .andExpect(jsonPath(item + ".title").doesNotExist())
                    .andExpect(jsonPath(item + ".width").doesNotExist())
                    .andExpect(jsonPath(item + ".favorites").doesNotExist())
                    .andExpect(jsonPath(item + ".thumbnailUrl").doesNotExist())
                    .andExpect(jsonPath(item + ".author").doesNotExist());
        }
    }

    @Test
    void authorsAreLoadedOnlyForVisibleItems() throws Exception {
        // 看不到的图纸的作者不存在：只给看得到的补作者时不受影响；连它也查的话 requireAuthors 会报 500
        long orphanDraft = insert("orphan", 999_999_999L, PatternStatus.DRAFT, false);
        addFavorite(VIEWER, orphanDraft, "2099-01-01 00:00:00");

        list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(orphanDraft))
                .andExpect(jsonPath("$.items[0].state").value("HIDDEN"));
    }

    @Test
    void authorSeesOwnUnpublishedPatternsAsVisible() throws Exception {
        long draft = insert("own-draft", VIEWER, PatternStatus.DRAFT, false);
        long offShelf = insert("own-offshelf", VIEWER, PatternStatus.OFF_SHELF, false);
        addFavorite(VIEWER, draft, "2099-01-01 00:00:01");
        addFavorite(VIEWER, offShelf, "2099-01-01 00:00:00");

        list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(draft))
                .andExpect(jsonPath("$.items[0].state").value("VISIBLE"))
                .andExpect(jsonPath("$.items[0].title").value(TITLE_PREFIX + "own-draft"))
                .andExpect(jsonPath("$.items[0].author.id").value(VIEWER))
                .andExpect(jsonPath("$.items[1].id").value(offShelf))
                .andExpect(jsonPath("$.items[1].state").value("VISIBLE"));
    }

    @Test
    void listsOnlyOwnFavorites() throws Exception {
        long mine = insert("mine", AUTHOR, PatternStatus.PUBLISHED, false);
        long others = insert("others", AUTHOR, PatternStatus.PUBLISHED, false);
        addFavorite(VIEWER, mine, "2099-01-01 00:00:00");
        // 别人的收藏更新：按 p.user_id 或不带 user_id 过滤时它会出现
        addFavorite(ANOTHER_AUTHOR, others, "2099-01-01 00:00:09");
        addFavorite(AUTHOR, others, "2099-01-01 00:00:09");

        list(viewerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 1))
                .andExpect(jsonPath("$.items[0].id").value(mine));
    }

    @Test
    void paginates() throws Exception {
        long first = insert("p1", AUTHOR, PatternStatus.PUBLISHED, false);
        long second = insert("p2", AUTHOR, PatternStatus.PUBLISHED, false);
        long third = insert("p3", AUTHOR, PatternStatus.PUBLISHED, false);
        addFavorite(VIEWER, first, "2099-01-01 00:00:03");
        addFavorite(VIEWER, second, "2099-01-01 00:00:02");
        addFavorite(VIEWER, third, "2099-01-01 00:00:01");

        list(viewerToken, 1, 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 3))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(first))
                .andExpect(jsonPath("$.items[1].id").value(second));
        list(viewerToken, 2, 2)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(baseline + 3))
                .andExpect(jsonPath("$.items[0].id").value(third));
    }

    @Test
    void emptyWhenNoFavorites() throws Exception {
        // 没有任何收藏的用户（会话里的 id 在 user 表里不存在也没关系，这个接口只按它过滤）
        list(login(999_999_999L), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(get("/patterns/favorites"))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 工具

    private ResultActions list(String token, Integer page, Integer size) throws Exception {
        var request = get("/patterns/favorites").header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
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

    /** 和接口同一个口径：收藏了、图纸没删除。 */
    private long visibleFavoriteCount(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM favorite f JOIN pattern p ON p.id = f.pattern_id "
                + "WHERE f.user_id = ? AND p.deleted = 0", Long.class, userId);
    }

    /** 收藏时间是 UTC，和库里其他 DATETIME 一样。 */
    private void addFavorite(long userId, long patternId, String createTime) {
        jdbc.update("INSERT INTO favorite (user_id, pattern_id, create_time) VALUES (?, ?, ?)",
                userId, patternId, createTime);
    }

    /** 3×2 的图纸，5 颗豆、2 种颜色，缩略图为空。用 KeyHolder 取自增 id。 */
    private long insert(String name, long authorId, PatternStatus status, boolean isDeleted) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO pattern (user_id, title, width, height, brand, bead_count, color_count, status, "
                            + "deleted) VALUES (?, ?, 3, 2, 'MARD', 5, 2, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, authorId);
            ps.setString(2, TITLE_PREFIX + name);
            ps.setInt(3, status.code());
            ps.setInt(4, isDeleted ? 1 : 0);
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
}
