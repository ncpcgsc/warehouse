#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SQL 备份「折叠」归档工具（archive_sql_backups.py）

把 D:\\Dwarehouse\\backup\\ 下散落的 *.sql 备份「折叠」成一个统一归档包，
解决「备份文件列表越滚越长、同名/同时点副本难以分辨」的问题。

设计原则（与 purge_all_data.py 一致）：
  1. **默认 dry-run**，只出清单和分析，不动任何文件；加 --execute 才真正打包。
  2. **绝不删除原件**：归档 = 压缩收纳，原件继续留在 backup\\ 根目录，
     保证「恢复」页面的既有可用性不受影响，也保证任何误操作可逆。
  3. **不碰 .jar**：只处理 *.sql（jar 备份另有归档策略）。
  4. **幂等**：同日归档包已存在时返回 exists 提示，需 --force 才覆盖。
  5. 归档前做 md5 去重分析，识别「同一时点反复 dump 出的冗余副本」，
     给出可人工复核的清理建议（**仅建议，不代删**）。

运行方式：
    # 预演（默认，只读）
    python archive_sql_backups.py

    # 真正打包归档
    python archive_sql_backups.py --execute

    # 强制覆盖当日归档包
    python archive_sql_backups.py --execute --force

产物：
    D:\\Dwarehouse\\backup\\sql-archive\\backup-sql_archive_<yyyyMMdd>.zip
    D:\\Dwarehouse\\backup\\sql-archive\\manifest_<yyyyMMdd>.txt   # 清单+大小+md5+分组
"""
import argparse
import hashlib
import re
import os
import sys
import zipfile
from collections import defaultdict
from datetime import datetime

# ============================ 集中配置区 ============================
CONFIG = {
    # 源目录（SQL 备份散落处）与归档输出目录
    'BACKUP_DIR': r'D:\Dwarehouse\backup',
    'ARCHIVE_SUBDIR': 'sql-archive',
    'ARCHIVE_PREFIX': 'backup-sql_archive',
    'DATE_PATTERN': '%Y%m%d',

    # 只归档这些后缀（明确不碰 .jar / .log / .txt）
    'INCLUDE_SUFFIXES': ('.sql',),

    # 单文件上限：超过则跳过并在清单中标注（防误把巨型 dump 塞进归档）
    'MAX_FILE_BYTES': 64 * 1024 * 1024,

    # 归档包压缩级别（SQL 文本 6 足够，9 收益有限且慢）
    'ZIP_COMPRESS_LEVEL': 6,
}
# ====================================================================


def md5_of(path, chunk=1024 * 1024):
    h = hashlib.md5()
    with open(path, 'rb') as f:
        while True:
            b = f.read(chunk)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def human(n):
    for u in ('B', 'KB', 'MB', 'GB'):
        if n < 1024 or u == 'GB':
            return f'{n:.1f}{U if (U := u) else "B"}'
        n /= 1024
    return f'{n:.1f}GB'


def scan_sql_files(backup_dir, suffixes):
    """返回 [(文件名, 绝对路径, 大小)]，按文件名排序；只含文件，不含目录。"""
    out = []
    try:
        names = os.listdir(backup_dir)
    except OSError as e:
        print(f'[ERROR] 无法读取备份目录 {backup_dir}: {e}')
        sys.exit(1)
    for name in sorted(names):
        p = os.path.join(backup_dir, name)
        if not os.path.isfile(p):
            continue
        if not name.lower().endswith(tuple(s.lower() for s in suffixes)):
            continue
        out.append((name, p, os.path.getsize(p)))
    return out


def main():
    ap = argparse.ArgumentParser(description='SQL 备份折叠归档（默认 dry-run）')
    ap.add_argument('--execute', action='store_true',
                    help='真正执行归档打包；不加则只做预演（不写任何文件）')
    ap.add_argument('--force', action='store_true',
                    help='当日归档包已存在时覆盖（不加则跳过）')
    args = ap.parse_args()

    backup_dir = CONFIG['BACKUP_DIR']
    if not os.path.isdir(backup_dir):
        print(f'[ERROR] 备份目录不存在: {backup_dir}')
        sys.exit(1)

    files = scan_sql_files(backup_dir, CONFIG['INCLUDE_SUFFIXES'])
    if not files:
        print('[INFO] 未发现任何 .sql 备份文件，无需归档。')
        return

    total = sum(sz for _, _, sz in files)
    print('=' * 74)
    print(f'SQL 备份「折叠」归档预演  源目录: {backup_dir}')
    print(f'待归档 .sql 文件: {len(files)} 个，合计 {human(total)}')
    print(f'模式: {"EXECUTE（将打包，不删除原件）" if args.execute else "DRY-RUN（只读预演，不写文件）"}')
    print('=' * 74)

    # ---- md5 去重分析：识别同一时点反复 dump 出的冗余副本 ----
    by_md5 = defaultdict(list)
    oversized = []
    md5_map = {}          # name -> md5，供清单输出复用（避免同一文件算两遍）
    for name, path, sz in files:
        md5_map[name] = md5_of(path)
        if sz > CONFIG['MAX_FILE_BYTES']:
            oversized.append((name, sz))
            continue
        by_md5[md5_map[name]].append((name, path, sz))

    dup_groups = {k: v for k, v in by_md5.items() if len(v) > 1}
    dup_bytes = sum(sum(x[2] for x in v[1:]) for v in dup_groups.values())

    print('\n[1] 文件清单（按业务类型 + 日期分组）')
    by_day = defaultdict(list)
    for name, path, sz in files:
        m = re.search(r'(2026\d{4})', name)
        day = m.group(1) if m else '未知日期'
        # 按前缀归并业务类型，便于一眼看出「哪类操作的快照」
        if name.startswith('pre-import'):
            kind = '导入前快照'
        elif name.startswith('pre_qa'):
            kind = 'QA前快照'
        elif name.startswith('pre_v18'):
            kind = '发版前快照'
        elif name.startswith('pre_'):
            kind = '运维前快照'
        elif name.startswith('warehouse'):
            kind = '定时/手工备份'
        elif name.startswith('qa_'):
            kind = 'QA快照'
        else:
            kind = '其他'
        by_day[(kind, day)].append((name, sz))
    cur = None
    for kind, day in sorted(by_day, key=lambda k: (k[1], k[0])):
        if kind != cur:
            print(f'  【{kind}】')
            cur = kind
        items = by_day[(kind, day)]
        print(f'    {day}: {len(items):2d} 个 / {human(sum(s for _, s in items))}')

    print(f'\n[2] 去重分析（md5 完全相同视为冗余副本）')
    if not dup_groups:
        print('  未发现内容完全相同的冗余副本。')
    else:
        print(f'  发现 {len(dup_groups)} 组冗余，冗余占用约 {human(dup_bytes)}：')
        for k, v in sorted(dup_groups.items(), key=lambda kv: -kv[1][0][2]):
            keep = v[0][0]
            print(f'   - 组 {k[:8]}: 保留 {keep}（{human(v[0][2])}）'
                  f' + 冗余 {len(v) - 1} 份 → '
                  + ', '.join(n for n, _, _ in v[1:]))
        print('  ※ 以上为清理建议（仅建议，本工具不代删；如需清理请人工确认）。')

    if oversized:
        print('\n[3] 超大文件（跳过打包，仍在清单中标注）')
        for n, s in oversized:
            print(f'  - {n}  {human(s)}')

    if not args.execute:
        print('\n' + '-' * 74)
        print('DRY-RUN 结束：未写入任何文件。确认无误后加 --execute 执行归档。')
        print(f'归档输出目录: {os.path.join(backup_dir, CONFIG["ARCHIVE_SUBDIR"])}')
        return

    # -------------------- 真正执行 --------------------
    out_dir = os.path.join(backup_dir, CONFIG['ARCHIVE_SUBDIR'])
    os.makedirs(out_dir, exist_ok=True)
    stamp = datetime.now().strftime(CONFIG['DATE_PATTERN'])
    zip_path = os.path.join(out_dir, f'{CONFIG["ARCHIVE_PREFIX"]}_{stamp}.zip')
    if os.path.exists(zip_path) and not args.force:
        print(f'\n[ABORT] 当日归档包已存在: {zip_path}')
        print('        确认要覆盖请加 --force。')
        sys.exit(1)

    manifest_path = os.path.join(out_dir, f'manifest_{stamp}.txt')
    lines = [
        f'SQL 备份折叠归档清单  生成时间: {datetime.now():%Y-%m-%d %H:%M:%S}',
        f'源目录: {backup_dir}',
        f'文件数: {len(files)}   原始合计: {human(total)}',
        f'归档包: {os.path.basename(zip_path)}',
        '',
        f'{"文件名":<58}{"大小(B)":>12}  {"MD5":<34}',
        '-' * 108,
    ]
    packed = skipped = 0
    packed_bytes = 0
    with zipfile.ZipFile(zip_path, 'w', zipfile.ZIP_DEFLATED,
                         compresslevel=CONFIG['ZIP_COMPRESS_LEVEL']) as zf:
        for name, path, sz in files:
            digest = md5_map[name]
            lines.append(f'{name:<58}{sz:>12}  {digest:<34}')
            if sz > CONFIG['MAX_FILE_BYTES']:
                lines[-1] += '   [SKIPPED-OVERSIZED]'
                skipped += 1
                continue
            zf.write(path, name)
            packed += 1
            packed_bytes += sz

    if dup_groups:
        lines += ['', '冗余副本分析（md5 相同）：']
        for k, v in sorted(dup_groups.items(), key=lambda kv: -kv[1][0][2]):
            lines.append(f'  组 {k[:8]}: ' + ' | '.join(n for n, _, _ in v))

    with open(manifest_path, 'w', encoding='utf-8') as f:
        f.write('\n'.join(lines) + '\n')

    zip_bytes = os.path.getsize(zip_path)
    ratio = (1 - zip_bytes / packed_bytes) * 100 if packed_bytes else 0
    print('\n' + '=' * 74)
    print('归档完成：')
    print(f'  归档包   : {zip_path}')
    print(f'  大小     : {human(zip_bytes)}（原始 {human(packed_bytes)}，压缩率 {ratio:.0f}%）')
    print(f'  清单     : {manifest_path}')
    print(f'  打包 {packed} 个 / 跳过 {skipped} 个（超大）')
    print(f'  原件保留 : 是（{len(files)} 个 .sql 仍留在 {backup_dir}）')
    print('=' * 74)


if __name__ == '__main__':
    main()
