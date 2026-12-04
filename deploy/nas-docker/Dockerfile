# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jre-jammy

ENV TZ=Asia/Shanghai

RUN apt-get update \
    && apt-get install -y --no-install-recommends mariadb-client ca-certificates \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY app/warehouse.jar /app/warehouse.jar
# v1.8.60 / SEC-01：外部覆盖配置（关闭 Druid 监控页 / 关闭 SQL 控制台日志 / 初始连接 5）。
# Spring Boot 自动加载「工作目录下的 application.yml」，WORKDIR=/app 且 ENTRYPOINT 的 CWD 即 /app，
# 故此文件会被拾取。历史上该文件从未进入任何交付面 —— 容器内 Druid 控制台默认开启且弱口令，
# 而 Druid StatViewServlet 是 Servlet 注册、不走 Sa-Token 的 MVC 拦截器（/druid 的 admin-only
# 登记对它无效），只能靠 enabled=false 关闭。
COPY app/application.yml /app/application.yml
COPY app/mariadb/bin/mariadb-dump.exe /app/mariadb/bin/mariadb-dump.exe
COPY app/mariadb/bin/mariadb.exe /app/mariadb/bin/mariadb.exe

# v1.8.62 仍以 Windows 相对路径调用 mariadb-dump.exe / mariadb.exe，
# 这里用 Linux 命令垫片补齐 --host/--port，使系统内「清空数据/导入前快照/快照恢复」可用。
RUN chmod +x /app/mariadb/bin/mariadb-dump.exe /app/mariadb/bin/mariadb.exe \
    && mkdir -p /app/upload /app/backup /app/import /app/logs \
    && ln -sfn /app/import/出入库管理系统2026.xlsx '/app/D:\Dwarehouse\出入库管理系统2026.xlsx'

EXPOSE 8081

ENTRYPOINT ["java", "-Xms128m", "-Xmx1g", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=200", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/warehouse.jar"]
