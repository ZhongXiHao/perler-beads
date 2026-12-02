package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

import tools.jackson.databind.json.JsonMapper;

/**
 * 发帖时先给图纸加了引用（ref_count + 1），之后插入帖子失败，ref_count 要一起回滚。
 * <p>
 * 用 @MockitoBean 把 PostMapper 换成插入必定失败的假对象；PatternRefService 是真的，写的是真实的 pattern 表。
 * 单独一个测试类：替换 Bean 会让 Spring 为它另建一个上下文，不影响其他测试。
 */
@SpringBootTest
@AutoConfigureMockMvc
class PostCreateRollbackIntegrationTest {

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

    @MockitoBean
    private PostMapper postMapper;

    private String token;

    @BeforeEach
    void login() {
        token = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void cleanUp() {
        PostCreateIntegrationTest.cleanUp(jdbc, redis);
        sessions.remove(token);
    }

    @Test
    void refCountRollsBackWhenInsertFails() throws Exception {
        long others = PostCreateIntegrationTest.pattern(jdbc, "rollback", 2, 1, false);
        when(postMapper.insert(any())).thenThrow(new DataIntegrityViolationException("模拟插入帖子失败"));

        mvc.perform(post("/posts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(PostCreateIntegrationTest.request(PostType.SHOWCASE, "rollback",
                                List.of(PostCreateIntegrationTest.IMG1), others, null))))
                .andExpect(status().isInternalServerError());

        assertThat(PostCreateIntegrationTest.refCount(jdbc, others)).isZero();
    }
}
