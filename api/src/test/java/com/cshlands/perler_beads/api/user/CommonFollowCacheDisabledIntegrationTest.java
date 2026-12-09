package com.cshlands.perler_beads.api.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;

/** 缓存关闭（perler.cache.enabled=false）时，共同关注直接用 MySQL 自连接，不读写 follows:{id}。 */
@SpringBootTest(properties = "perler.cache.enabled=false")
@AutoConfigureMockMvc
class CommonFollowCacheDisabledIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;
    @Autowired
    private StringRedisTemplate redis;

    private String token1;

    @BeforeEach
    void setUp() {
        token1 = sessions.create(new LoginUser(1, "u1", "", LoginUser.ROLE_USER));
        redis.delete(List.of("follows:1", "follows:2"));
    }

    @AfterEach
    void cleanUp() {
        sessions.remove(token1);
    }

    @Test
    void readsFromDatabaseWithoutTouchingRedis() throws Exception {
        mvc.perform(get("/users/{id}/common-follows", 2).header(HttpHeaders.AUTHORIZATION, "Bearer " + token1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[0].followed").value(true));

        assertThat(redis.hasKey("follows:1")).isFalse();
        assertThat(redis.hasKey("follows:2")).isFalse();
    }
}
