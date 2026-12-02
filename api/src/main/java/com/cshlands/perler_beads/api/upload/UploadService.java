package com.cshlands.perler_beads.api.upload;

import com.cshlands.perler_beads.api.common.exception.BizException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 图片上传：存到本地目录 {@code {perler.upload.dir}/yyyy/MM/{32 位十六进制}.{ext}}，通过 /api/uploads/** 作为静态资源访问
 * （见 {@link UploadWebConfig}）。
 * <p>
 * 大小限制（5MB）在 application.yaml 的 spring.servlet.multipart 里配置：超出时请求在进 Controller 之前就被拒绝，
 * 框架返回 413。
 */
@Service
class UploadService {
    /** 返回给前端的地址前缀，带 context-path。发帖接口按这个格式校验图片地址。 */
    static final String URL_PREFIX = "/api/uploads/";
    private static final int HEADER_LENGTH = 12;

    private final Path root;

    UploadService(@Value("${perler.upload.dir}") String dir) {
        this.root = UploadWebConfig.resolveRoot(dir);
    }

    /**
     * 保存一张图片，返回访问地址。格式按文件头判断，不信任文件名和 Content-Type；保存时的扩展名也由文件头决定，
     * 文件名由后端生成，不使用用户上传的文件名（避免路径穿越和同名覆盖）。
     */
    UploadedImageVO uploadImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BizException(UploadErrorCode.UPLOAD_FILE_INVALID);
        }
        String ext = detectExtension(file);
        LocalDate today = LocalDate.now();
        String relative = String.format("%04d/%02d/%s.%s", today.getYear(), today.getMonthValue(),
                UUID.randomUUID().toString().replace("-", ""), ext);
        Path target = root.resolve(relative);
        try {
            // 目录已存在不算错；用 mkdirs() 的话，目录已存在时返回 false，容易被当成失败
            Files.createDirectories(target.getParent());
            // 必须传绝对路径：传相对路径的话，Tomcat 会把它接在自己的临时工作目录后面
            file.transferTo(target);
        } catch (IOException e) {
            throw new IllegalStateException("保存上传文件失败：" + target, e);
        }
        return new UploadedImageVO(URL_PREFIX + relative);
    }

    /**
     * 根据文件开头的字节（magic number）判断真实格式，返回小写扩展名；不是 JPEG / PNG / WebP 时抛 UPLOAD_FILE_INVALID。
     * 只证明开头像图片，不保证整个文件能解码。
     */
    private static String detectExtension(MultipartFile file) {
        byte[] header;
        try (InputStream in = file.getInputStream()) {
            // read(byte[]) 不保证读满，可能只读到一部分就返回；readNBytes 会一直读到 12 个字节或文件结束
            header = in.readNBytes(HEADER_LENGTH);
        } catch (IOException e) {
            throw new IllegalStateException("读取上传文件失败", e);
        }
        if (header.length == HEADER_LENGTH) {
            if (startsWith(header, 0, 0xFF, 0xD8, 0xFF)) {
                return "jpg";
            }
            if (startsWith(header, 0, 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n')) {
                return "png";
            }
            // RIFF 容器：第 4~7 字节是长度，第 8~11 字节是具体格式
            if (startsWith(header, 0, 'R', 'I', 'F', 'F') && startsWith(header, 8, 'W', 'E', 'B', 'P')) {
                return "webp";
            }
        }
        throw new BizException(UploadErrorCode.UPLOAD_FILE_INVALID);
    }

    /** header 从 offset 开始的字节是否等于 signature。 */
    private static boolean startsWith(byte[] header, int offset, int... signature) {
        for (int i = 0; i < signature.length; i++) {
            if (header[offset + i] != (byte) signature[i]) {
                return false;
            }
        }
        return true;
    }
}
