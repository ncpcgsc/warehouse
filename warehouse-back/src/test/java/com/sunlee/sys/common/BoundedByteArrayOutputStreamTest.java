package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CON-12：外部进程输出缓冲必须有界（v1.8.51）。
 *
 * <p>修复前用无上限 {@code ByteArrayOutputStream} 承接 mariadb.exe 的 stdout，
 * 进程异常刷屏会一路增长到 OOM；本断言在回退后必然 FAIL。
 */
class BoundedByteArrayOutputStreamTest {

    @Test
    @DisplayName("★ CON-12：超过上限后停止写入并置截断标志")
    void capsOutputAndMarksTruncated() {
        BoundedByteArrayOutputStream b = new BoundedByteArrayOutputStream(10);
        byte[] data = "0123456789ABCDE".getBytes(StandardCharsets.UTF_8);
        b.write(data, 0, data.length);
        assertEquals(10, b.size(), "缓冲大小不得超过上限");
        assertEquals("0123456789", b.toString(StandardCharsets.UTF_8));
        assertTrue(b.isTruncated());
    }

    @Test
    @DisplayName("★ CON-12：单字节写入同样受上限约束")
    void singleByteWriteIsCapped() {
        BoundedByteArrayOutputStream b = new BoundedByteArrayOutputStream(3);
        for (int i = 0; i < 10; i++) {
            b.write('x');
        }
        assertEquals(3, b.size());
        assertTrue(b.isTruncated());
        assertEquals("xxx", b.toString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("未超上限时不截断，内容完整")
    void belowLimitKeepsEverything() {
        BoundedByteArrayOutputStream b = new BoundedByteArrayOutputStream(1024);
        byte[] data = "hello".getBytes(StandardCharsets.UTF_8);
        b.write(data, 0, data.length);
        assertEquals("hello", b.toString(StandardCharsets.UTF_8));
        assertFalse(b.isTruncated());
        assertEquals(1024, b.maxBytes());
    }
}
