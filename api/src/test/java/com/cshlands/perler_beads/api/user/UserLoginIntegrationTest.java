package com.cshlands.perler_beads.api.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

/**
 * 登录流程集成测试，连本地 docker compose 起的 MySQL 和 Redis。
 * 新注册的测试手机号用 199 开头的随机号，测试结束后删掉，不污染开发数据。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserLoginIntegrationTest {

    /** 03-dev-seed.sql 里的用户 1。 */
    private static final String SEED_PHONE = "13800000001";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private JdbcTemplate jdbc;

    private final String newPhone = "199" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM user_info WHERE user_id IN (SELECT id FROM (SELECT id FROM user WHERE phone = ?) t)",
                newPhone);
        jdbc.update("DELETE FROM user WHERE phone = ?", newPhone);
        redis.delete(UserService.CODE_KEY_PREFIX + newPhone);
    }

    @Test
    void seedUserLogsInAndOut() throws Exception {
        String token = login(SEED_PHONE);

        mvc.perform(get("/user/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.nickName").value("拼豆小白"))
                .andExpect(jsonPath("$.role").value(0))
                .andExpect(jsonPath("$.phone").doesNotExist());

        mvc.perform(post("/user/logout").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNoContent());

        mvc.perform(get("/user/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void newPhoneIsRegisteredWithUserInfo() throws Exception {
        String token = login(newPhone);

        mvc.perform(get("/user/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nickName").value("豆友_" + newPhone.substring(7)));

        Long userId = jdbc.queryForObject("SELECT id FROM user WHERE phone = ?", Long.class, newPhone);
        Integer infoRows = jdbc.queryForObject("SELECT COUNT(*) FROM user_info WHERE user_id = ?", Integer.class, userId);
        assertThat(infoRows).isEqualTo(1);
    }

    @Test
    void codeCanOnlyBeUsedOnce() throws Exception {
        sendCode(newPhone);
        String code = redis.opsForValue().get(UserService.CODE_KEY_PREFIX + newPhone);

        mvc.perform(loginRequest(newPhone, code)).andExpect(status().isOk());
        mvc.perform(loginRequest(newPhone, code))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER_CODE_INVALID"));
    }

    @Test
    void wrongCodeIsRejected() throws Exception {
        sendCode(newPhone);
        String code = redis.opsForValue().get(UserService.CODE_KEY_PREFIX + newPhone);
        String wrong = code.equals("000000") ? "111111" : "000000";

        mvc.perform(loginRequest(newPhone, wrong))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER_CODE_INVALID"));
    }

    @Test
    void invalidPhoneIsRejectedByValidation() throws Exception {
        mvc.perform(post("/user/code").contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors[0].field").value("phone"));
    }

    @Test
    void protectedPathRequiresLogin() throws Exception {
        mvc.perform(get("/user/me"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/user/me").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    private String login(String phone) throws Exception {
        sendCode(phone);
        String code = redis.opsForValue().get(UserService.CODE_KEY_PREFIX + phone);
        String body = mvc.perform(loginRequest(phone, code))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private void sendCode(String phone) throws Exception {
        mvc.perform(post("/user/code").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"phone\":\"" + phone + "\"}"))
                .andExpect(status().isNoContent());
    }

    private static org.springframework.test.web.servlet.RequestBuilder loginRequest(String phone, String code) {
        return post("/user/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone\":\"" + phone + "\",\"code\":\"" + code + "\"}");
    }
}
