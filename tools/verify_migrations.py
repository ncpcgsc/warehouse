# -*- coding: utf-8 -*-
"""迁移脚本登记校验器（v1.8.82 / P2-6）—— 只读，不连库，不改文件。

给 mysql/ 目录的 47 个手工 SQL 补「版本追踪 + 防漏执行」层。与 schema_diff.py 分工：
  * 本工具（静态文本层）：脚本是否都登记了、建出的结构是否都沉淀到新装路径；
  * schema_diff.py（运行实例层）：新装路径灌库后与现场库逐表/列/索引比对。

用法：
    python tools/verify_migrations.py              # 校验，0=全过 1=有失败 2=运行错误
    python tools/verify_migrations.py --self-test  # 真注入坏样本跑同一判定函数（防恒真）

退出码：0 = 全 PASS；1 = 有 FAIL；2 = 运行错误（缺文件/编码）。
"""
import argparse
import os
import re
import sys

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MYSQL_DIR = os.path.join(REPO_ROOT, 'mysql')
MANIFEST = os.path.join(MYSQL_DIR, 'MIGRATION_MANIFEST.md')
BASELINE = os.path.join(MYSQL_DIR, 'warehouse.sql')
MIGRATION = os.path.join(MYSQL_DIR, 'init_migrations.sql')
HUB_FILES = {'warehouse.sql', 'init_migrations.sql'}

ROW_RE = re.compile(r'^\|\s*([\w.\-]+\.sql)\s*\|\s*(\S+)\s*\|\s*(\S+)\s*\|\s*(\S+)\s*\|')
VER_RE = re.compile(r'^v\d{3,4}$')


def strip_comments(s):
    s = re.sub(r'/\*.*?\*/', '', s, flags=re.S)
    return re.sub(r'--[^\n]*', '', s)


def read(path):
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read()


def ddl_objects(body):
    """提取脚本声明的 DDL 对象名（表/列/索引/约束），用于 R2 防漏执行核对。"""
    objs = set()
    for m in re.finditer(r'CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?`?(\w+)`?', body, re.I):
        objs.add(m.group(1))
    for m in re.finditer(r'ALTER\s+TABLE\s+`?(\w+)`?\s+ADD\s+(?:COLUMN\s+)?`?(\w+)`?', body, re.I):
        objs.add(m.group(2))
    for m in re.finditer(r'(?:CREATE\s+(?:UNIQUE\s+)?INDEX|ADD\s+(?:UNIQUE\s+)?INDEX)\s+`?(\w+)`?', body, re.I):
        objs.add(m.group(1))
    for m in re.finditer(r'ADD\s+CONSTRAINT\s+`?(\w+)`?', body, re.I):
        objs.add(m.group(1))
    return objs


def parse_manifest():
    return _parse_manifest_text(read(MANIFEST))


def _parse_manifest_text(text):
    entries, dup = {}, []
    for line in text.splitlines():
        m = ROW_RE.match(line.strip())
        if not m:
            continue
        name, ver, kind, cover = m.group(1), m.group(2), m.group(3), m.group(4)
        if name in entries:
            dup.append(name)
        entries[name] = (ver, kind, cover)
    return entries, dup


def evaluate(disk, entries, dup, init_text, newpath, texts):
    """纯判定函数：输入全部为内存数据，输出问题列表。check() 与 self_test() 共用。"""
    problems = []
    reg = set(entries) | HUB_FILES
    for f in sorted(disk - reg):
        problems.append('R1 磁盘有未登记脚本：%s' % f)
    for f in sorted(reg - disk):
        problems.append('R1 登记了不存在的文件：%s' % f)

    if dup:
        problems.append('R4 清单重复登记：%s' % ', '.join(sorted(set(dup))))
    for name, (ver, _kind, _cover) in sorted(entries.items()):
        if ver != '-' and not VER_RE.match(ver):
            problems.append('R4 版本号格式非法：%s -> %s' % (name, ver))

    for name in sorted(disk):
        if name in HUB_FILES:
            continue
        text = texts.get(name, '')
        if not text.strip():
            problems.append('R5 空脚本：%s' % name)
            continue
        if name not in entries:
            continue
        _ver, _kind, cover = entries[name]
        if cover == '是' and name not in init_text:
            problems.append('R3 标记「是」但 init_migrations.sql 未引用：%s' % name)
        missing = [o for o in ddl_objects(strip_comments(text))
                   if not re.search(r'`?' + re.escape(o) + r'`?', newpath, re.I)]
        if missing:
            problems.append('R2 %s 的 DDL 对象未进入新装路径：%s'
                            % (name, ','.join(sorted(missing))))
    return problems


def gather():
    for p, label in ((BASELINE, 'warehouse.sql'), (MIGRATION, 'init_migrations.sql'),
                     (MANIFEST, 'MIGRATION_MANIFEST.md')):
        if not os.path.isfile(p):
            raise RuntimeError('缺少必需文件：%s' % label)
    entries, dup = parse_manifest()
    init_text = read(MIGRATION)
    newpath = read(BASELINE) + init_text
    disk = {f for f in os.listdir(MYSQL_DIR) if f.endswith('.sql')}
    texts = {f: read(os.path.join(MYSQL_DIR, f)) for f in disk}
    return disk, entries, dup, init_text, newpath, texts


def check():
    return evaluate(*gather())


def self_test():
    """真注入坏样本：对同一 evaluate() 喂入被污染的入参，证明每条规则会新增对应问题。"""
    print('== 自测：向同一判定函数注入坏样本，证明每条规则可检出（不写磁盘）==')
    disk, entries, dup, init_text, newpath, texts = gather()
    baseline = evaluate(disk, entries, dup, init_text, newpath, texts)
    if baseline:
        print('  [FAIL] 基线不干净，无法自测：%s' % baseline[:3])
        return 1

    samples = []

    # R1：磁盘多出一个未登记脚本（同时喂入其文本，避免 R5 误判）
    d1 = set(disk) | {'ghost_probe.sql'}
    t1 = dict(texts); t1['ghost_probe.sql'] = '-- ghost\n'
    samples.append(('R1 漏登记脚本', d1, entries, dup, init_text, newpath, t1, 'R1 磁盘有未登记脚本：ghost_probe.sql'))

    # R1 反向：清单登记了不存在的脚本
    e2 = dict(entries); e2['phantom_not_on_disk.sql'] = ('-', '结构', '等价写入')
    samples.append(('R1 幽灵登记', disk, e2, dup, init_text, newpath, texts, 'R1 登记了不存在的文件：phantom_not_on_disk.sql'))

    # R2：给一个已有脚本注入新装路径里不存在的表
    t3 = dict(texts)
    t3['cleanup_dirty_data.sql'] = texts['cleanup_dirty_data.sql'] + '\nCREATE TABLE `zzz_probe_absent` (id int);\n'
    samples.append(('R2 结构未沉淀', disk, entries, dup, init_text, newpath, t3, 'R2 cleanup_dirty_data.sql 的 DDL 对象未进入新装路径：zzz_probe_absent'))

    # R3：把一个「等价写入」脚本改标为「是」
    e4 = dict(entries); e4['cleanup_dirty_data.sql'] = ('-', '数据修复', '是')
    samples.append(('R3 假引用标记', disk, e4, dup, init_text, newpath, texts,
                    'R3 标记「是」但 init_migrations.sql 未引用：cleanup_dirty_data.sql'))

    # R4：坏版本编码
    e5 = dict(entries); e5['archive_stock_flow.sql'] = ('vX999', '运维/归档', '等价写入')
    samples.append(('R4 版本号非法', disk, e5, dup, init_text, newpath, texts,
                    'R4 版本号格式非法：archive_stock_flow.sql -> vX999'))

    # R5：空脚本
    t6 = dict(texts); t6['cleanup_dirty_data.sql'] = '   \n'
    samples.append(('R5 空脚本', disk, entries, dup, init_text, newpath, t6,
                    'R5 空脚本：cleanup_dirty_data.sql'))

    ok = True
    for label, *rest in samples:
        expected = rest[-1]
        args = rest[:-1]
        problems = evaluate(*args)
        detected = expected in problems
        print('  [%s] %s' % ('PASS' if detected else 'FAIL', label))
        if not detected:
            print('       期望命中：%s' % expected)
            print('       实际：%s' % problems[:5])
        ok &= detected
    print('自测结论：%s' % ('6 个坏样本全部被对应规则检出（非恒真）'
                            if ok else '存在恒真/漏检规则，须修正'))
    return 0 if ok else 1


def main():
    ap = argparse.ArgumentParser(description='迁移脚本登记校验器（只读）')
    ap.add_argument('--self-test', action='store_true', help='真注入坏样本跑同一判定函数')
    args = ap.parse_args()
    if args.self_test:
        sys.exit(self_test())
    try:
        problems = check()
    except RuntimeError as ex:
        print('运行错误：%s' % ex)
        sys.exit(2)
    if problems:
        print('❌ 迁移脚本校验未通过（%d 项）：' % len(problems))
        for p in problems:
            print('   -', p)
        sys.exit(1)
    disk = [f for f in os.listdir(MYSQL_DIR) if f.endswith('.sql')]
    print('✅ 迁移脚本校验通过：%d 个 SQL（2 枢纽 + %d 增量）全部登记且新装覆盖完整'
          % (len(disk), len(disk) - 2))
    sys.exit(0)


if __name__ == '__main__':
    main()
