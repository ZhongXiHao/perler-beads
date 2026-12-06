package com.cshlands.perler_beads.api.pattern;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * GET /patterns/{id} 可见性：已发布所有人可见；草稿和已下架只有作者可见，其他人（包括匿名）一律 404。
 * 作者是种子用户 1，其他用户是种子用户 2。状态直接用 SQL 改，不依赖还没写的发布接口。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PatternDetailIntegrationTest {

    private static final String TITLE_PREFIX = "it-detail-";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JsonMapper json;
    @Autowired
    private SqlSessionTemplate sqlSession;
    @MockitoSpyBean
    private PatternMapper patternMapper;

    private String authorToken;
    private String otherToken;
    private long patternId;

    @BeforeEach
    void createDraft() throws Exception {
        authorToken = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
        otherToken = sessions.create(new LoginUser(2, "像素画师", "", LoginUser.ROLE_USER));

        String body = mvc.perform(post("/patterns")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "title", TITLE_PREFIX + "draft",
                                "width", 1,
                                "height", 1,
                                "brand", "MARD",
                                "palette", List.of(1),
                                "grid", "AQ=="))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        patternId = ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbc.queryForList("SELECT id FROM pattern WHERE title LIKE ?", Long.class, TITLE_PREFIX + "%");
        for (Long id : ids) {
            jdbc.update("DELETE FROM pattern_color WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern_data WHERE pattern_id = ?", id);
            jdbc.update("DELETE FROM pattern WHERE id = ?", id);
            redis.delete(List.of("cache:pattern:" + id, "cache:pattern:data:" + id, "cache:pattern:stat:" + id));   // GET 写入的缓存
        }
        sessions.remove(authorToken);
        sessions.remove(otherToken);
    }

    @Test
    void draftIsVisibleOnlyToAuthor() throws Exception {
        mvc.perform(asAuthor()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(asOther()).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
        // 匿名访问草稿也要 404，不能是 401，否则能据此探测草稿是否存在
        mvc.perform(anonymous()).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
    }

    @Test
    void publishedIsVisibleToEveryone() throws Exception {
        setStatus(PatternStatus.PUBLISHED);

        mvc.perform(asAuthor()).andExpect(status().isOk());
        mvc.perform(asOther()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        mvc.perform(anonymous()).andExpect(status().isOk())
                .andExpect(jsonPath("$.author.id").value(1))
                .andExpect(jsonPath("$.palette[0].code").value("A1"))
                .andExpect(jsonPath("$.grid").value("AQ=="));
    }

    @Test
    void offShelfIsVisibleOnlyToAuthor() throws Exception {
        setStatus(PatternStatus.OFF_SHELF);

        mvc.perform(asAuthor()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OFF_SHELF"));
        mvc.perform(asOther()).andExpect(status().isNotFound());
        mvc.perform(anonymous()).andExpect(status().isNotFound());
    }

    @Test
    void deletedIsInvisibleEvenToAuthor() throws Exception {
        setStatus(PatternStatus.PUBLISHED);
        jdbc.update("UPDATE pattern SET deleted = 1 WHERE id = ?", patternId);
        evictMeta();

        mvc.perform(asAuthor()).andExpect(status().isNotFound());
        mvc.perform(anonymous()).andExpect(status().isNotFound());
    }

    @Test
    void unknownIdIsNotFound() throws Exception {
        mvc.perform(get("/patterns/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PATTERN_NOT_FOUND"));
        redis.delete("cache:pattern:" + Long.MAX_VALUE);   // 不存在也会缓存空值标记
    }

    // ---------------------------------------------------------------- 只读一次 pattern 行

    @Test
    void detailReadsPatternRowOnce() throws Exception {
        // 可见性判断和组装共用一份元数据；缓存没命中时只查一次库，命中后不再查。
        // 写操作用的 selectPatternById（不过滤 deleted、带计数）详情不再使用
        setStatus(PatternStatus.PUBLISHED);
        clearInvocations(patternMapper);

        mvc.perform(anonymous()).andExpect(status().isOk());
        verify(patternMapper, times(1)).selectPatternMetaById(patternId);

        mvc.perform(anonymous()).andExpect(status().isOk());
        verify(patternMapper, times(1)).selectPatternMetaById(patternId);   // 第二次命中缓存，还是 1 次
        verify(patternMapper, never()).selectPatternById(any());
    }

    @Test
    void visibilityAndContentComeFromTheSameRead() throws Exception {
        // 读到 pattern 行之后，作者马上撤回了图纸。可见性和内容如果分两次查，第二次读到的是草稿，
        // 匿名用户会拿到草稿内容（拆分 getDetail 时复现过：200 且 status 为 DRAFT）
        setStatus(PatternStatus.PUBLISHED);
        PatternMapper real = sqlSession.getMapper(PatternMapper.class);   // 不经过 spy 的真实 Mapper
        AtomicInteger reads = new AtomicInteger();
        doAnswer(invocation -> {
            PatternMetaRow row = real.selectPatternMetaById(invocation.<Long>getArgument(0));
            if (reads.incrementAndGet() == 1) {
                // 只改库、不删缓存：模拟撤回发生在这次读取之后。撤回接口删缓存要等这次重建写完（同一把锁）
                jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", PatternStatus.DRAFT.code(), patternId);
            }
            return row;
        }).when(patternMapper).selectPatternMetaById(any());

        // 判断时是已发布，返回的也必须是那一刻的已发布内容
        mvc.perform(anonymous()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
    }

    // ---------------------------------------------------------------- 工具方法

    /** 直接改库，绕过了发布、撤回接口，所以要像它们一样删掉元数据缓存。 */
    private void setStatus(PatternStatus status) {
        jdbc.update("UPDATE pattern SET status = ? WHERE id = ?", status.code(), patternId);
        evictMeta();
    }

    private void evictMeta() {
        redis.delete("cache:pattern:" + patternId);
    }

    private MockHttpServletRequestBuilder asAuthor() {
        return get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + authorToken);
    }

    private MockHttpServletRequestBuilder asOther() {
        return get("/patterns/{id}", patternId).header(HttpHeaders.AUTHORIZATION, "Bearer " + otherToken);
    }

    private MockHttpServletRequestBuilder anonymous() {
        return get("/patterns/{id}", patternId);
    }
}
