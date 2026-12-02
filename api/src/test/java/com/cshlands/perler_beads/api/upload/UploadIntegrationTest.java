package com.cshlands.perler_beads.api.upload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.cshlands.perler_beads.api.common.auth.LoginSessions;
import com.cshlands.perler_beads.api.common.auth.LoginUser;
import com.jayway.jsonpath.JsonPath;

/**
 * POST /uploads/images 和上传后的静态访问。
 * <p>
 * 上传目录指向一个临时目录，全部测试结束后删除。MockMvc 不真正解析 multipart，5MB 的大小限制测不到，用 curl 验证过。
 */
@SpringBootTest
@AutoConfigureMockMvc
class UploadIntegrationTest {

    private static final Path ROOT = createTempDir();

    private static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R');
    private static final byte[] JPG = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0);
    private static final byte[] WEBP = bytes('R', 'I', 'F', 'F', 30, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' ');

    @Autowired
    private MockMvc mvc;
    @Autowired
    private LoginSessions sessions;

    private String token;

    @DynamicPropertySource
    static void uploadDir(DynamicPropertyRegistry registry) {
        registry.add("perler.upload.dir", ROOT::toString);
    }

    @BeforeEach
    void login() {
        token = sessions.create(new LoginUser(1, "拼豆小白", "", LoginUser.ROLE_USER));
    }

    @AfterEach
    void logout() {
        sessions.remove(token);
    }

    @AfterAll
    static void deleteDir() throws IOException {
        try (Stream<Path> paths = Files.walk(ROOT)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    // ---------------------------------------------------------------- 成功

    @Test
    void savesEachFormatAndServesItPublicly() throws Exception {
        assertUploadedAndServed(PNG, "a.png", "png", MediaType.IMAGE_PNG_VALUE);
        assertUploadedAndServed(JPG, "a.jpg", "jpg", MediaType.IMAGE_JPEG_VALUE);
        assertUploadedAndServed(WEBP, "a.webp", "webp", "image/webp");
    }

    @Test
    void extensionComesFromContentNotFilename() throws Exception {
        // 内容是 PNG，文件名和 Content-Type 都说是 jpg
        String url = upload(new MockMultipartFile("file", "photo.jpg", MediaType.IMAGE_JPEG_VALUE, PNG))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(url, "$.url")).endsWith(".png");
    }

    @Test
    void urlMatchesFormatAcceptedByPosts() throws Exception {
        String body = upload(new MockMultipartFile("file", "../../evil.png", "image/png", PNG))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(body, "$.url");

        LocalDate today = LocalDate.now();
        assertThat(url).matches(String.format("/api/uploads/%04d/%02d/[0-9a-f]{32}\\.png",
                today.getYear(), today.getMonthValue()));
        // 用户给的文件名（包括 ../）不会出现在保存路径里
        assertThat(Files.exists(ROOT.resolve(url.substring("/api/uploads/".length())))).isTrue();
    }

    @Test
    void repeatedUploadsInSameMonthAllSucceed() throws Exception {
        // 第二次上传时月份目录已经存在
        for (int i = 0; i < 3; i++) {
            upload(new MockMultipartFile("file", "a.png", "image/png", PNG)).andExpect(status().isCreated());
        }
    }

    // ---------------------------------------------------------------- 失败

    @Test
    void rejectsFilesThatAreNotImages() throws Exception {
        byte[] html = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        // 第 8~11 字节是 WEBP，但开头不是 RIFF
        byte[] fakeWebp = bytes('X', 'X', 'X', 'X', 0, 0, 0, 0, 'W', 'E', 'B', 'P', '<', 'h', 't', 'm');
        byte[] truncatedPng = Arrays.copyOf(PNG, 8);   // 签名完整，但不满 12 个字节
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);

        long before = savedFileCount();
        for (byte[] content : new byte[][] {html, fakeWebp, truncatedPng, svg, new byte[0]}) {
            upload(new MockMultipartFile("file", "a.jpg", MediaType.IMAGE_JPEG_VALUE, content))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("UPLOAD_FILE_INVALID"));
        }
        assertThat(savedFileCount()).isEqualTo(before);   // 一个都没保存
    }

    @Test
    void missingFileIsBadRequest() throws Exception {
        // 字段名不对
        upload(new MockMultipartFile("image", "a.png", "image/png", PNG))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UPLOAD_FILE_INVALID"));
        // 不是 multipart 请求
        mvc.perform(post("/uploads/images").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UPLOAD_FILE_INVALID"));
    }

    @Test
    void requiresLogin() throws Exception {
        mvc.perform(multipart("/uploads/images").file(new MockMultipartFile("file", "a.png", "image/png", PNG)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cannotEscapeUploadDirectory() throws Exception {
        Files.writeString(ROOT.getParent().resolve(ROOT.getFileName() + "-secret.txt"), "secret");
        try {
            mvc.perform(get("/uploads/../" + ROOT.getFileName() + "-secret.txt")).andExpect(status().isNotFound());
            mvc.perform(get("/uploads/%2e%2e/" + ROOT.getFileName() + "-secret.txt")).andExpect(status().isNotFound());
        } finally {
            Files.delete(ROOT.getParent().resolve(ROOT.getFileName() + "-secret.txt"));
        }
        mvc.perform(get("/uploads/2026/")).andExpect(status().isNotFound());   // 不列出目录
    }

    // ---------------------------------------------------------------- 工具方法

    private void assertUploadedAndServed(byte[] content, String filename, String ext, String contentType)
            throws Exception {
        String body = upload(new MockMultipartFile("file", filename, contentType, content))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(body, "$.url");
        assertThat(url).endsWith("." + ext);

        // 匿名访问；MockMvc 不带 context-path，去掉 /api
        mvc.perform(get(url.substring("/api".length())))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, contentType))
                .andExpect(content().bytes(content));
    }

    private ResultActions upload(MockMultipartFile file) throws Exception {
        return mvc.perform(multipart("/uploads/images").file(file)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private static long savedFileCount() throws IOException {
        try (Stream<Path> paths = Files.walk(ROOT)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    private static byte[] bytes(int... values) {
        byte[] result = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }
        return result;
    }

    private static Path createTempDir() {
        try {
            return Files.createTempDirectory("perler-uploads-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
