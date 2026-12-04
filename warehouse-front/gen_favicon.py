# -*- coding: utf-8 -*-
"""生成 public/favicon.ico（v1.8.61）

背景：index.html 一直引用 /favicon.ico，但工程无 public/ 目录 → 浏览器标签页 404、
显示默认图标。favicon.svg 已覆盖现代浏览器，.ico 仍需为旧内核与 Windows 快捷方式兜底。

不依赖 Pillow：自行光栅化（4x 超采样抗锯齿）→ zlib 编码 PNG → 封装 ICO。
图形与 src/components/BrandLogo.vue、public/favicon.svg 保持一致：
圆角方块 + 品牌渐变 #2563eb→#0ea5e9 + 白色八齿齿轮。
"""
import math
import os
import struct
import zlib

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'public', 'favicon.ico')

C1 = (0x25, 0x63, 0xEB)  # 品牌主色
C2 = (0x0E, 0xA5, 0xE9)  # 品牌辅色
WHITE = (255, 255, 255)
SS = 4  # 超采样倍数


def inside_badge(x, y):
    """圆角方块：x,y ∈ [2,46]，圆角半径 12"""
    if x < 2 or x > 46 or y < 2 or y > 46:
        return False
    cx = min(max(x, 14.0), 34.0)
    cy = min(max(y, 14.0), 34.0)
    return math.hypot(x - cx, y - cy) <= 12.0


def inside_gear(x, y):
    """八齿齿轮：中心圆 r=10 + 8 个旋转矩形齿"""
    dx, dy = x - 24.0, y - 24.0
    if math.hypot(dx, dy) <= 10.0:
        return True
    for k in range(8):
        a = math.radians(k * 45.0)
        # 逆旋转到齿的局部坐标系
        lx = dx * math.cos(-a) - dy * math.sin(-a) + 24.0
        ly = dx * math.sin(-a) + dy * math.cos(-a) + 24.0
        if 21.2 <= lx <= 26.8 and 6.5 <= ly <= 14.5:
            return True
    return False


def sample(x, y):
    """返回 (r,g,b,a)，坐标为 48 空间"""
    if not inside_badge(x, y):
        return (0, 0, 0, 0)
    t = min(max((x + y) / 96.0, 0.0), 1.0)
    grad = tuple(int(round(C1[i] + (C2[i] - C1[i]) * t)) for i in range(3))
    if math.hypot(x - 24.0, y - 24.0) <= 4.6:
        return grad + (255,)
    if inside_gear(x, y):
        return WHITE + (255,)
    return grad + (255,)


def render(size):
    rows = []
    step = 48.0 / size
    for py in range(size):
        row = bytearray([0])  # PNG filter: None
        for px in range(size):
            acc = [0, 0, 0, 0]
            for sy in range(SS):
                for sx in range(SS):
                    r, g, b, a = sample((px + (sx + 0.5) / SS) * step,
                                        (py + (sy + 0.5) / SS) * step)
                    acc[0] += r * a
                    acc[1] += g * a
                    acc[2] += b * a
                    acc[3] += a
            n = SS * SS
            alpha = acc[3] / n
            if acc[3] > 0:
                row += bytes((int(round(acc[0] / acc[3])),
                              int(round(acc[1] / acc[3])),
                              int(round(acc[2] / acc[3])),
                              int(round(alpha))))
            else:
                row += b'\x00\x00\x00\x00'
        rows.append(bytes(row))
    return b''.join(rows)


def png(size):
    def chunk(tag, data):
        return (struct.pack('>I', len(data)) + tag + data
                + struct.pack('>I', zlib.crc32(tag + data) & 0xFFFFFFFF))

    ihdr = struct.pack('>IIBBBBB', size, size, 8, 6, 0, 0, 0)
    idat = zlib.compress(render(size), 9)
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr)
            + chunk(b'IDAT', idat) + chunk(b'IEND', b''))


def main():
    sizes = [16, 32, 64]
    images = [png(s) for s in sizes]
    header = struct.pack('<HHH', 0, 1, len(sizes))
    offset = 6 + 16 * len(sizes)
    entries, blobs = b'', b''
    for s, data in zip(sizes, images):
        entries += struct.pack('<BBBBHHII', s, s, 0, 0, 1, 32, len(data), offset)
        offset += len(data)
        blobs += data
    with open(OUT, 'wb') as f:
        f.write(header + entries + blobs)
    print('written %s  %d bytes  sizes=%s' % (OUT, os.path.getsize(OUT), sizes))


if __name__ == '__main__':
    main()
