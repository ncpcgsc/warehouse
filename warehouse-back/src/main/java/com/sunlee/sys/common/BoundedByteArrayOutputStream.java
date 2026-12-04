package com.sunlee.sys.common;

import java.io.ByteArrayOutputStream;

/**
 * 有界字节缓冲（v1.8.51 · CON-12）。
 *
 * <p>外部进程（mariadb-dump / mariadb.exe）的 stdout/stderr 原先直接
 * {@code transferTo(new ByteArrayOutputStream())}：进程若异常刷屏，缓冲会无限增长直到 OOM。
 * 本实现在达到上限后<b>静默丢弃后续字节</b>并置截断标志，保证内存占用恒定；
 * 截断只影响「错误信息能展示多少」，不影响恢复结果判定（判定依据是进程退出码）。
 */
public class BoundedByteArrayOutputStream extends ByteArrayOutputStream {

    private final int maxBytes;
    private boolean truncated;

    public BoundedByteArrayOutputStream(int maxBytes) {
        super(Math.min(maxBytes, 8192));
        this.maxBytes = maxBytes;
    }

    @Override
    public synchronized void write(int b) {
        if (size() >= maxBytes) {
            truncated = true;
            return;
        }
        super.write(b);
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        int allowed = Math.min(len, Math.max(0, maxBytes - size()));
        if (allowed <= 0) {
            truncated = true;
            return;
        }
        super.write(b, off, allowed);
        if (allowed < len) {
            truncated = true;
        }
    }

    public synchronized boolean isTruncated() {
        return truncated;
    }

    public int maxBytes() {
        return maxBytes;
    }
}
