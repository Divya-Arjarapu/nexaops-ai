# syntax=docker/dockerfile:1
# Multi-stage build: compile with Maven, run on a minimal JRE as a non-root user.
# Tests run in CI (GitHub Actions), not during the image build, to keep free build minutes low.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline || true
COPY src ./src
RUN mvn -B -q -DskipTests package && cp target/nexaops-backend-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S nexaops && adduser -S -G nexaops -H -s /sbin/nologin nexaops
WORKDIR /app
COPY --from=build --chown=nexaops:nexaops /workspace/app.jar /app/app.jar
USER nexaops
EXPOSE 8080
# Sized for a 512 MB free instance: bounded heap/metaspace, serial GC, C1-only JIT for faster cold starts.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=55 -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -Xss512k -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
