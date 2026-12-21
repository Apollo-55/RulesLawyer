# syntax=docker/dockerfile:1
# Multi-stage build for RulesLawyer (glibc-based JRE for DJL / ONNX Runtime compatibility)
FROM docker.io/library/eclipse-temurin:21-jdk-jammy AS builder

WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 \
    chmod +x mvnw && ./mvnw dependency:go-offline -B \
    -Daether.transport.http.retryHandler.count=5 \
    -Daether.transport.http.retryHandler.interval=2000

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw package -DskipTests -B \
    -Daether.transport.http.retryHandler.count=5 \
    -Daether.transport.http.retryHandler.interval=2000 && \
    cp target/RulesLawyer-*.jar /build/app.jar

FROM docker.io/library/eclipse-temurin:21-jre-jammy

RUN apt-get update && \
    apt-get install -y --no-install-recommends curl && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd --gid 10001 ruleslawyer && \
    useradd --uid 10001 --gid 10001 --create-home --home-dir /app --shell /usr/sbin/nologin ruleslawyer && \
    mkdir -p /app/data/markdown /app/data/model-cache && \
    chown -R 10001:10001 /app

COPY --from=builder --chown=10001:10001 /build/app.jar /app/app.jar

USER 10001:10001
WORKDIR /app

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65.0 -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError"
ENV RULESLAWYER_MARKDOWN_DIR="/app/data/markdown"
ENV RULESLAWYER_TRANSFORMER_CACHE_DIR="/app/data/model-cache"

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
