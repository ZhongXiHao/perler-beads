package com.cshlands.perler_beads.api.common.exception;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

class GlobalExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new TestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void bizExceptionUsesErrorCodeStatusAndCode() throws Exception {
        mvc.perform(get("/biz"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("TEST_CONFLICT"))
                .andExpect(jsonPath("$.detail").value("自定义提示"))
                .andExpect(jsonPath("$.instance").value("/biz"));
    }

    @Test
    void bizExceptionFallsBackToDefaultMessage() throws Exception {
        mvc.perform(get("/unauthorized"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.detail").value("请先登录"));
    }

    @Test
    void validationErrorListsFields() throws Exception {
        mvc.perform(post("/valid")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\",\"width\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.errors.length()").value(2))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field == 'width')]").exists());
    }

    @Test
    void unknownExceptionReturns500WithoutInternalDetails() throws Exception {
        mvc.perform(get("/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(content().string(not(containsString("secret"))));
    }

    @Test
    void frameworkExceptionAlsoReturnsProblemDetail() throws Exception {
        mvc.perform(post("/biz"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(405));
    }

    enum TestErrorCode implements ErrorCode {
        TEST_CONFLICT;

        @Override
        public HttpStatus status() {
            return HttpStatus.CONFLICT;
        }

        @Override
        public String message() {
            return "默认提示";
        }
    }

    record CreateRequest(@NotBlank String title, @Positive int width) {
    }

    @RestController
    static class TestController {

        @GetMapping("/biz")
        void biz() {
            throw new BizException(TestErrorCode.TEST_CONFLICT, "自定义提示");
        }

        @GetMapping("/unauthorized")
        void unauthorized() {
            throw new BizException(CommonErrorCode.UNAUTHORIZED);
        }

        @PostMapping("/valid")
        void valid(@Valid @RequestBody CreateRequest request) {
        }

        @GetMapping("/boom")
        void boom() {
            throw new IllegalStateException("secret internal state");
        }
    }
}
