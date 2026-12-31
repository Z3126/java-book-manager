# syntax=docker/dockerfile:1
#
# 图书管理与个人阅读工作台 后端镜像（多阶段构建）
#   docker build -t java-book-manager:local .
#   docker run --rm -p 8080:8080 -v library-data:/app/data java-book-manager:local
#
# 默认：H2 文件库持久化到卷 /app/data，演示数据默认关闭（DEMO_DATA_ENABLED=false）。
# 改用 MySQL / MariaDB：
#   docker run --rm -p 8080:8080 \
#     -e SPRING_PROFILES_ACTIVE=mysql -e DB_URL='jdbc:mysql://db:3306/reading_workspace?...' \
#     -e DB_USERNAME=reading_app -e DB_PASSWORD='***' java-book-manager:local
#   （mysql/mariadb profile 在 application-*.yml 中已默认 DEMO_DATA_ENABLED=false，数据持久化由外部数据库负责，无需挂载卷）
#
# 说明：构建阶段只需要 pom.xml 与 src/（见 .dockerignore），不复制本机路径、数据库文件或任何凭据。
# 镜像标签使用主版本滚动标签；正式发布建议固定到 digest。本仓库开发环境 Docker daemon 不可用，镜像未在本地实测构建。

# ---------- 阶段 1：Maven 构建 ----------
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# 先解析依赖并缓存到镜像层；pom.xml 未变化时后续构建不会重复下载
COPY pom.xml ./
RUN mvn -B -ntp -q dependency:go-offline

COPY src ./src
RUN mvn -B -ntp -DskipTests package

# ---------- 阶段 2：JRE 17 运行（非 root） ----------
FROM eclipse-temurin:17-jre-jammy

ENV SERVER_PORT=8080 \
    DB_URL="jdbc:h2:file:/app/data/reading-workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH" \
    DB_USERNAME=sa \
    DB_PASSWORD="" \
    DB_DRIVER_CLASS_NAME=org.h2.Driver \
    DEMO_DATA_ENABLED=false \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8"

WORKDIR /app

# 非特权账号运行；/app/data 为 H2 文件库的数据卷目录
RUN groupadd --system --gid 1001 appgroup \
    && useradd --system --uid 1001 --gid appgroup --home-dir /app --shell /usr/sbin/nologin appuser \
    && mkdir -p /app/data \
    && chown -R appuser:appgroup /app

COPY --from=build --chown=appuser:appgroup /build/target/book-manager.jar /app/app.jar

USER appuser
VOLUME ["/app/data"]
EXPOSE 8080

# 健康检查：读取 /actuator/health 的聚合状态（公开端点，只返回 {"status":"UP"}）。
# 镜像内含 bash，用 /dev/tcp 发请求，不额外安装 curl；端口跟随 SERVER_PORT。
HEALTHCHECK --interval=30s --timeout=5s --start-period=45s --retries=3 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${SERVER_PORT:-8080} && printf 'GET /actuator/health HTTP/1.0\\r\\nHost: localhost\\r\\nConnection: close\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
