#!/usr/bin/env python3
"""v1.8.65 安装包独立校验（不依赖打包脚本内部状态，只看产物本身）。

校验面：
  1. 结构：关键物料齐全、mariadb/data 必须被排除、条目数下限。
  2. jar：md5 与构建产物一致；内嵌 static 含 favicon、v1.8.65 版本号、品牌主色 #2563eb；
     内嵌快照 mapper 必须是新价格口径（PRICE-02，v1.8.63 闸门保留）。
  3. 脚本（v1.8.62 起）：start.bat / setup.bat / update.bat / backup.bat 均为加固版
     —— 无 timeout /t、含 ping -n；start.bat 另需含 OPS-02 显式浏览器探测段；
     全部必须 GBK 编码 + 纯 CRLF（中文 Windows 代码页 936）。
  4. 文档：安装说明.md 当前版本为 v1.8.65，且不再把 v1.8.63 标为当前版本。
  5. 种子：warehouse.sql 不含 DROP DATABASE / CREATE DATABASE / USE `warehouse`。
  6. v1.8.65 新增：jar 内 logging.file.name、same-site: Lax、ForbiddenException.class、
     CorsConfig 的 app.cors.enabled 开关。
"""
import hashlib
import io
import os
import sys
import zipfile

ROOT = r'C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse'
ZIP = os.path.join(ROOT, 'warehouse-v1.8.65-install.zip')
JAR = os.path.join(ROOT, 'warehouse-back/target/warehouse-1.8.65.jar')
# 构建完成后由独立命令写入实际 md5（禁止用期望值自证恒真）
EXPECT_JAR_MD5 = '9153fb8fb3b0e70cdce6be8dabbb0575'

problems = []
notes = []


def bad(msg):
    problems.append(msg)


if not os.path.exists(ZIP):
    raise SystemExit('[ERROR] 安装包不存在: ' + ZIP)
if not os.path.exists(JAR):
    raise SystemExit('[ERROR] 构建产物不存在: ' + JAR)

zip_size = os.path.getsize(ZIP)
zip_md5 = hashlib.md5(open(ZIP, 'rb').read()).hexdigest()

with zipfile.ZipFile(ZIP) as zf:
    names = zf.namelist()
    notes.append('条目数: %d' % len(names))
    notes.append('大小: %d B (%.1f MB)' % (zip_size, zip_size / 1024 / 1024))
    notes.append('zip md5: %s' % zip_md5)

    # ---- 1. 结构 ----
    for must in ('jre/bin/java.exe', 'mariadb/bin/mariadbd.exe', 'warehouse.jar',
                 'warehouse.sql', 'application.yml', 'start.bat', 'setup.bat',
                 'update.bat', 'backup.bat', 'stop.bat', 'backup-on-exit.bat',
                 'install_backup_task.bat', 'build.bat', '安装说明.md', 'upload/.gitkeep'):
        if must not in names:
            bad('包内缺少 %s' % must)
    if any(n.startswith('mariadb/data/') for n in names):
        bad('包内含 mariadb/data —— 会带出旧库，违反 setup.bat 初始化新库约定')
    if len(names) < 300:
        bad('条目数异常偏少（%d），疑似物料缺失' % len(names))

    # ---- 2. jar ----
    jar_in_zip = zf.read('warehouse.jar')
    jar_md5 = hashlib.md5(jar_in_zip).hexdigest()
    notes.append('包内 jar md5: %s' % jar_md5)
    if jar_md5 != EXPECT_JAR_MD5:
        bad('包内 jar md5 与预期不符: %s != %s' % (jar_md5, EXPECT_JAR_MD5))
    src_md5 = hashlib.md5(open(JAR, 'rb').read()).hexdigest()
    if src_md5 != jar_md5:
        bad('包内 jar 与构建产物 md5 不一致（src=%s）' % src_md5)

    # jar 内嵌静态资源（读包内 jar，避免依赖 target 目录状态）
    import tempfile
    with tempfile.TemporaryDirectory() as td:
        jpath = os.path.join(td, 'w.jar')
        io.open(jpath, 'wb').write(jar_in_zip)
        with zipfile.ZipFile(jpath) as jz:
            jn = jz.namelist()
            for must in ('BOOT-INF/classes/static/index.html',
                         'BOOT-INF/classes/static/favicon.ico',
                         'BOOT-INF/classes/static/favicon.svg'):
                if must not in jn:
                    bad('jar 内缺少 %s' % must)
            static_js = [n for n in jn if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')]
            static_css = [n for n in jn if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.css')]
            if not static_js or not static_css:
                bad('jar 内 static/assets 缺少 js 或 css')
            else:
                hit_ver = False
                for n in static_js:
                    if b'1.8.65' in jz.read(n):
                        hit_ver = True
                        break
                if not hit_ver:
                    bad('jar 内前端产物未发现版本号 1.8.65')
                hit_color = False
                for n in static_css:
                    if b'--el-color-primary: #2563eb' in jz.read(n):
                        hit_color = True
                        break
                if not hit_color:
                    bad('jar 内 CSS 未发现品牌主色 --el-color-primary: #2563eb')

            # v1.8.63 / PRICE-02：内嵌快照 mapper 必须是新价格口径
            mpath = 'BOOT-INF/classes/mapper/bus/InventorySnapshotMapper.xml'
            if mpath not in jn:
                bad('jar 内缺少 %s' % mpath)
            else:
                import re as _re3
                xml = jz.read(mpath).decode('utf-8', 'ignore')
                code_xml = _re3.sub(r'(?s)<!--.*?-->', ' ', xml)  # 红线 80/89：先剥注释
                if 'COALESCE(pa.avgPrice, g.price, 0)' not in code_xml:
                    bad('jar 内快照 mapper 未使用加权平均入库价口径（PRICE-02 未生效）')
                if 'IFNULL(g.price, 0)' in code_xml:
                    bad('jar 内快照 mapper 仍含旧档案价写法 IFNULL(g.price, 0)')
                if 't.stockQuantity * t.price' not in code_xml:
                    bad('jar 内快照 mapper 金额未由外层「数量 × 单价」计算')

            # v1.8.65 / OBS-01 + ERR-02 + SEC-02
            yml_path = 'BOOT-INF/classes/application.yml'
            if yml_path not in jn:
                bad('jar 内缺少 %s' % yml_path)
            else:
                yml_txt = jz.read(yml_path).decode('utf-8', 'ignore')
                if './logs/warehouse.log' not in yml_txt:
                    bad('jar 内 application.yml 未配置日志落盘（OBS-01 未生效）')
                if 'same-site: Lax' not in yml_txt:
                    bad('jar 内 application.yml 未显式声明 Cookie SameSite（SEC-02 未生效）')
            if 'BOOT-INF/classes/com/sunlee/sys/exception/ForbiddenException.class' not in jn:
                bad('jar 内缺少 ForbiddenException.class（ERR-02 未生效）')
            cors_cls = 'BOOT-INF/classes/com/sunlee/sys/config/CorsConfig.class'
            if cors_cls not in jn:
                bad('jar 内缺少 %s' % cors_cls)
            elif b'app.cors.enabled' not in jz.read(cors_cls):
                bad('jar 内 CorsConfig 无 app.cors.enabled 开关（SEC-02 未生效）')

    # ---- 3. 脚本加固 ----
    # 注意（红线 89 探针自指）：注释里会引用被禁用的写法（如 OPS-02 注释中的 "start http://..."），
    # 若对全文做子串匹配会命中注释本身而误报。故先剥离 rem / :: 注释行与空行，只对可执行语句判定。
    def code_bytes(b):
        out = []
        for line in b.split(b'\r\n'):
            s = line.strip()
            if not s:
                continue
            low = s.lower()
            if low.startswith(b'rem ') or low == b'rem' or low.startswith(b'::'):
                continue
            out.append(s)
        return b'\r\n'.join(out)

    import re as _re
    for bat in ('start.bat', 'setup.bat', 'update.bat', 'backup.bat'):
        if bat not in names:
            continue
        b = zf.read(bat)
        code = code_bytes(b)
        if b'timeout /t' in code:
            bad('%s 可执行语句仍含 timeout /t —— 非 v1.8.62 加固版' % bat)
        if b'ping -n' not in code:
            bad('%s 可执行语句缺少 ping -n 等待语句' % bat)
        try:
            b.decode('gbk')
        except UnicodeDecodeError:
            bad('%s 不是 GBK 编码' % bat)
        if b'\r\n' not in b or b.count(b'\n') != b.count(b'\r\n'):
            bad('%s 换行符不是纯 CRLF' % bat)
        if b[:3] == b'\xef\xbb\xbf':
            bad('%s 含 UTF-8 BOM' % bat)
    if 'start.bat' in names:
        sb = zf.read('start.bat')
        scode = code_bytes(sb)
        if b'OPS-02' not in sb:
            bad('start.bat 缺少 OPS-02 显式浏览器探测段')
        # 反向断言：可执行语句中不得出现把地址直接交给默认处理器的 start http
        if _re.search(rb'(?im)^\s*start\s+http', scode):
            bad('start.bat 可执行语句仍含 start http —— 会交给默认 HTTP 处理器（OPS-02 未生效）')
        if b'!BROWSER!' not in scode:
            bad('start.bat 缺少 !BROWSER! 延迟展开（括号块会提前闭合）')
        if b'goto :NO_BROWSER' not in scode:
            bad('start.bat 缺少 goto :NO_BROWSER 分支')
        if b'msedge.exe' not in scode or b'chrome.exe' not in scode:
            bad('start.bat 缺少 Edge / Chrome 显式探测路径')
        # v1.8.65 / OBS-01b: javaw stdout/stderr must land on disk (strip comments first)
        if b'> logs\\console.log 2>&1"' not in scode:
            bad('start.bat 未把 javaw 输出重定向到 logs\\console.log（OBS-01b 未生效）')
        if b'%COMSPEC% /c "jre\\bin\\javaw.exe' not in scode:
            bad('start.bat 未用 cmd /c + 相对路径拉起 javaw（OBS-01b 未生效）')
        if b'if not exist "logs" mkdir "logs"' not in scode:
            bad('start.bat 启动前未创建 logs 目录（OBS-01b 未生效）')

    # ---- 4. 文档 ----
    if '安装说明.md' in names:
        doc = zf.read('安装说明.md').decode('utf-8')
        if '# 备品备件库存管理系统 v1.8.65 — 安装部署指南' not in doc:
            bad('安装说明.md 标题不是 v1.8.65')
        if '**当前版本：v1.8.65**' not in doc:
            bad('安装说明.md 未把 v1.8.65 标为当前版本')
        if '当前版本：v1.8.63' in doc:
            bad('安装说明.md 仍把 v1.8.63 标为当前版本')

    # ---- 5. 种子 ----
    if 'warehouse.sql' in names:
        seed = zf.read('warehouse.sql').decode('utf-8', 'ignore')
        for danger in ('DROP DATABASE', 'CREATE DATABASE', 'USE `warehouse`'):
            if danger in seed:
                bad('warehouse.sql 含危险语句「%s」' % danger)
        first = seed.splitlines()[0] if seed.splitlines() else ''
        if first.startswith('WARNING'):
            bad('warehouse.sql 首行是客户端 WARNING 文本而非 SQL')

print('==== v1.8.65 安装包校验 ====')
for n in notes:
    print('  ' + n)
if problems:
    print('\n[FAIL] %d 项问题：' % len(problems))
    for p in problems:
        print('  - ' + p)
    sys.exit(1)
print('\n[PASS] 全部校验通过')
