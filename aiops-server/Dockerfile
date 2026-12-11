# =====================================================================
# AIOps 后端镜像（多阶段构建）
#   构建阶段：JDK 8 + Maven 打可执行 jar
#   运行阶段：仅 JRE 8 + jar，非 root 运行
# 构建上下文为仓库根目录：
#   docker build -f aiops-server/Dockerfile -t aiops-server:local .
# =====================================================================

# ---------- 构建阶段 ----------
FROM maven:3.9-eclipse-temurin-8 AS build
WORKDIR /build

# 先单独拷 pom 拉依赖：源码改动不会让这一层失效
# settings.xml 把 central 指向镜像站，避免 CI 出口 IP 被 Maven Central 限流（429）
COPY aiops-server/pom.xml ./
COPY aiops-server/docker/maven-settings.xml /build/settings.xml
RUN mvn -B -ntp -s /build/settings.xml dependency:go-offline || true

COPY aiops-server/src ./src

# 网络抖动时最多重试 3 次，避免一次限流就整条流水线红
RUN set -eux; \
    for i in 1 2 3; do \
        if mvn -B -ntp -s /build/settings.xml -DskipTests package; then break; fi; \
        echo "maven package failed (attempt ${i}), retrying..."; \
        sleep 20; \
    done; \
    cp target/aiops-server.jar /build/app.jar

# ---------- 运行阶段 ----------
FROM eclipse-temurin:8-jre-alpine

# wget 用于 HEALTHCHECK，busybox 自带；时区保证日志时间与本地一致
RUN apk add --no-cache tzdata \
    && addgroup -S app \
    && adduser -S -G app app

WORKDIR /app
COPY --from=build /build/app.jar /app/app.jar
RUN chown -R app:app /app

USER app

# jdk.tls.client.protocols=TLSv1.2：temurin 8u5xx 的默认 ClientHello 会带 TLS 1.3 套件，
# 阿里云 DashScope 网关会回 handshake_failure；锁定 1.2 后握手正常（8u514 实测）
ENV SPRING_PROFILES_ACTIVE=docker \
    TZ=Asia/Shanghai \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Duser.timezone=Asia/Shanghai -Djdk.tls.client.protocols=TLSv1.2"

EXPOSE 8080

# /api/health 在 SecurityConfig 中已放行，无需认证
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
    CMD wget -q -O- http://127.0.0.1:8080/api/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
