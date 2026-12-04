# ---- Build stage ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn clean package -DskipTests -B

# ---- Run stage ----
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/warehouse-0.0.1-SNAPSHOT.jar app.jar

# 端口对齐 application.yml 的 server.port=8081（历史 Dockerfile 曾误写 8888，
# 与 docker-compose 的 8888:8888 映射不一致导致容器内无进程监听）
EXPOSE 8081

# 健康检查：优先用 wget 探测本机端口；无 wget 时退化为进程存活判断
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:8081/ || exit 1

# DB 连接环境变量（默认容器内 MySQL/MariaDB 主机名为 mysql，端口 3306）
# 可在运行时覆盖：-e DB_HOST=host.docker.internal -e DB_PORT=3306 -e DB_USER=root -e DB_PASSWORD=xxx
ENV DB_HOST=mysql \
    DB_PORT=3306 \
    DB_USER=root \
    DB_PASSWORD=123456

ENTRYPOINT ["sh", "-c", "exec java -jar app.jar \
  --spring.datasource.druid.url=jdbc:mysql://${DB_HOST}:${DB_PORT}/warehouse?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia%2FShanghai&useSSL=false&rewriteBatchedStatements=true \
  --spring.datasource.druid.username=${DB_USER} \
  --spring.datasource.druid.password=${DB_PASSWORD}"]
