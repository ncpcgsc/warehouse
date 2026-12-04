# -*- coding: utf-8 -*-
"""交付前一致性核验：把功能图示里的口径（控制器/端点/路由/表）与实际源码对账。

两个必须注意的解析陷阱（本项目实测踩到）：
  1. 本项目用的是**方法级裸 @RequestMapping("xxx")**（不带前导斜杠、不带 method），
     不是 @GetMapping 风格。区分类级/方法级的唯一可靠办法是看它出现在 `class` 关键字之前还是之后。
  2. 匹配 CREATE TABLE 前**必须剥离 SQL 注释**：注释里一句
     "-- 可重复执行：CREATE TABLE IF NOT EXISTS / information_schema 判列"
     会让正则回溯后把 "IF" 当成表名。同理 XML 标签也要先剥。
"""
import re, glob, os

BASE = os.path.join('warehouse-back', 'src', 'main', 'java')
QUOTED = r'''["']([^"']*)["']'''

files = sorted(glob.glob(os.path.join(BASE, '**', '*Controller.java'), recursive=True))
eps = set()
method_count = 0
per_ctrl = []

for f in files:
    s = open(f, encoding='utf-8').read()
    cls_pos = s.find('class ')
    # 所有 @RequestMapping，按位置区分类级/方法级
    hits = list(re.finditer(r'@RequestMapping\s*\(\s*(?:value\s*=\s*)?' + QUOTED, s))
    cls_path = ''
    n = 0
    for m in hits:
        p = m.group(1)
        if m.start() < cls_pos:
            cls_path = p                      # class 之前的那个 = 类级路径
        else:
            full = re.sub(r'/+', '/', cls_path.rstrip('/') + '/' + p.lstrip('/'))
            eps.add(full)
            n += 1
    # 也兼容 get/post 风格（若有）
    for m in re.finditer(r'@(Get|Post|Put|Delete|Patch)Mapping\s*(\(\s*(?:value\s*=\s*)?' + QUOTED + r')?', s):
        p = m.group(2) or ''
        eps.add(re.sub(r'/+', '/', cls_path.rstrip('/') + '/' + p.lstrip('/')))
        n += 1
    method_count += n
    per_ctrl.append((os.path.basename(f)[:-5], cls_path, n))

print('Controller 文件          :', len(files))
print('方法级端点注解总数       :', method_count)
print('可调用端点(路径去重)     :', len(eps))

# 前端路由
rf = os.path.join('warehouse-front', 'src', 'router', 'index.ts')
if os.path.exists(rf):
    t = open(rf, encoding='utf-8').read()
    paths = re.findall(r"path:\s*['\"]([^'\"]+)", t)
    real = [p for p in paths if not p.startswith('/:')]
    print('前端路由 path 条目       :', len(paths), '(去通配 %d → %d 条)' % (len(paths) - len(real), len(real)))


def strip_sql_comments(sql):
    sql = re.sub(r'/\*.*?\*/', ' ', sql, flags=re.S)
    sql = re.sub(r'^\s*--.*$', '', sql, flags=re.M)
    sql = re.sub(r'\s--[^\n]*', ' ', sql)
    return sql


tabs = {}
for s_ in ['warehouse.sql', os.path.join('mysql', 'init_migrations.sql')]:
    if os.path.exists(s_):
        t = strip_sql_comments(open(s_, encoding='utf-8', errors='ignore').read())
        for name in re.findall(r'CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?[`"]?(\w+)', t, re.I):
            tabs.setdefault(name, os.path.basename(s_))
print('种子 SQL 建表数          :', len(tabs))
for extra in sorted(glob.glob(os.path.join('mysql', 'update_*.sql'))) + \
             sorted(glob.glob(os.path.join('mysql', 'archive_*.sql'))):
    t = strip_sql_comments(open(extra, encoding='utf-8', errors='ignore').read())
    add = [n for n in re.findall(r'CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?[`"]?(\w+)', t, re.I)
           if n not in tabs and n.lower() not in ('if', 'exists')]
    if add:
        print('  迁移新增表 %-30s: %s' % (os.path.basename(extra), add))
        for n in add:
            tabs[n] = os.path.basename(extra)
print('全部表(含迁移)           :', len(tabs))
