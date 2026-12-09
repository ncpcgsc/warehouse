package com.sunlee.sys.controller;

import com.sunlee.sys.common.AppFileUtils;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P1-4：图片上传必须校验真实文件头，不能只信扩展名。
 */
class FileControllerImageMagicV1872Test {

    @TempDir
    Path tempDir;

    private String originalUploadPath;
    private FileController controller;

    @BeforeEach
    void setUp() {
        originalUploadPath = AppFileUtils.UPLOAD_PATH;
        AppFileUtils.UPLOAD_PATH = tempDir.toString() + File.separator;
        controller = new FileController();
    }

    @AfterEach
    void tearDown() {
        AppFileUtils.UPLOAD_PATH = originalUploadPath;
    }

    @Test
    void uploadFile_rejectsTextRenamedAsPng() {
        MockMultipartFile fake = new MockMultipartFile(
                "mf", "fake.png", "image/png", "this-is-not-a-png".getBytes());

        assertThrows(BusinessException.class, () -> controller.uploadFile(fake),
                "伪造图片后缀必须在落盘前被拒绝");
    }

    @Test
    void uploadFile_acceptsRealPngHeader() {
        byte[] png = new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D
        };
        MockMultipartFile image = new MockMultipartFile("mf", "ok.png", "image/png", png);

        com.sunlee.sys.common.UploadResult result = assertDoesNotThrow(() -> controller.uploadFile(image));
        String relativePath = result.getPath();
        assertTrue(Files.exists(tempDir.resolve(relativePath)), "合法图片应成功落盘");
    }

    @Test
    void uploadFile_acceptsRealPngWithShortReadStream() {
        byte[] png = new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D
        };
        // 每次只读 1 字节，模拟分片输入流：若使用单次 read(byte[]) 会短读并误判。
        MockMultipartFile oneByte = new MockMultipartFile("mf", "onebyte.png", "image/png", png) {
            @Override
            public InputStream getInputStream() throws IOException {
                return new InputStream() {
                    private int pos;

                    @Override
                    public int read() {
                        return pos < png.length ? png[pos++] & 0xff : -1;
                    }

                    @Override
                    public int read(byte[] b, int off, int len) {
                        if (pos >= png.length || len == 0) {
                            return -1;
                        }
                        b[off] = (byte) read();
                        return 1;
                    }
                };
            }
        };

        com.sunlee.sys.common.UploadResult result = assertDoesNotThrow(() -> controller.uploadFile(oneByte));
        assertTrue(Files.exists(tempDir.resolve(result.getPath())),
                "分片输入流中的合法 PNG 不应被短读误判");
    }
}
