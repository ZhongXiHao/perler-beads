package com.cshlands.perler_beads.api.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * NewPostRequest 的默认值和注解校验（单元测试，不启动 Spring）。
 * 从 JSON 反序列化再校验，和 Controller 里 @Valid @RequestBody 的顺序一致：先构造（紧凑构造器补默认值），再校验。
 */
class NewPostRequestTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void optionalFieldsGetDefaults() {
        NewPostRequest request = parse("{\"type\": \"PATTERN_SHARE\", \"title\": \"小爱心\", \"patternId\": 12}");

        assertThat(request.content()).isEmpty();
        assertThat(request.images()).isEmpty();
        assertThat(request.shopId()).isNull();
        assertThat(violations(request)).isEmpty();
    }

    @Test
    void titleIsStripped() {
        NewPostRequest request = parse("{\"type\": \"SHOWCASE\", \"title\": \"  照着小爱心拼完了 \\n\"}");

        assertThat(request.title()).isEqualTo("照着小爱心拼完了");
    }

    @Test
    void blankTitleIsRejectedAfterStripping() {
        assertThat(violations(parse("{\"type\": \"SHOWCASE\", \"title\": \"   \"}")))
                .containsEntry("title", "标题不能为空");
    }

    @Test
    void missingTypeAndTitleAreRejected() {
        assertThat(violations(parse("{}")))
                .containsEntry("type", "帖子类型不能为空")
                .containsEntry("title", "标题不能为空");
    }

    @Test
    void tooLongTitleAndContentAreRejected() {
        String title = "豆".repeat(65);
        String content = "豆".repeat(2049);
        Map<String, String> errors = violations(parse(
                "{\"type\": \"SHOWCASE\", \"title\": \"" + title + "\", \"content\": \"" + content + "\"}"));

        assertThat(errors)
                .containsEntry("title", "标题不能超过 64 个字")
                .containsEntry("content", "正文不能超过 2048 个字");
    }

    @Test
    void moreThanNineImagesAreRejected() {
        String images = "\"/api/uploads/a.jpg\"" + ", \"/api/uploads/a.jpg\"".repeat(9);   // 10 张
        assertThat(violations(parse("{\"type\": \"SHOWCASE\", \"title\": \"t\", \"images\": [" + images + "]}")))
                .containsEntry("images", "最多 9 张图片");
    }

    @Test
    void nullOrBlankImageGivesFieldErrorInsteadOfNpe() {
        // List.copyOf 遇到 null 会抛 NPE，变成没有 code 的 400；这里要得到字段级的错误
        NewPostRequest request = parse("{\"type\": \"SHOWCASE\", \"title\": \"t\", \"images\": [\"/api/uploads/a.jpg\", null, \" \"]}");

        assertThat(violations(request))
                .containsEntry("images[1].<list element>", "图片地址不能为空")
                .containsEntry("images[2].<list element>", "图片地址不能为空");
    }

    @Test
    void imagesAreReadOnly() {
        NewPostRequest request = parse("{\"type\": \"SHOWCASE\", \"title\": \"t\", \"images\": [\"/api/uploads/a.jpg\"]}");

        assertThatThrownBy(() -> request.images().add("/api/uploads/b.jpg"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static NewPostRequest parse(String json) {
        return JSON.readValue(json, NewPostRequest.class);
    }

    /** 属性路径 → 提示；同一路径只有一条错误时够用。 */
    private static Map<String, String> violations(NewPostRequest request) {
        Set<ConstraintViolation<NewPostRequest>> violations = validator.validate(request);
        return violations.stream().collect(Collectors.toMap(
                v -> v.getPropertyPath().toString(), ConstraintViolation::getMessage));
    }
}
