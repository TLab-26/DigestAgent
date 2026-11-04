FROM eclipse-temurin:21-jdk-noble AS builder
WORKDIR /app

COPY --chmod=0755 gradlew ./
COPY gradle gradle
COPY build.gradle.kts settings.gradle.kts ./

RUN --mount=type=cache,target=/root/.gradle ./gradlew dependencies --no-daemon

COPY src src

RUN --mount=type=cache,target=/root/.gradle ./gradlew bootJar --no-daemon -x test && \
    java -Djarmode=tools -jar build/libs/*.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:21-jre-noble
WORKDIR /app

RUN addgroup --system spring && adduser --system --ingroup spring spring
USER spring:spring

COPY --from=builder --chown=spring:spring /app/extracted/dependencies/ ./
COPY --from=builder --chown=spring:spring /app/extracted/spring-boot-loader/ ./
COPY --from=builder --chown=spring:spring /app/extracted/snapshot-dependencies/ ./
COPY --from=builder --chown=spring:spring /app/extracted/application/ ./

EXPOSE 8080

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-XX:+ExitOnOutOfMemoryError", "org.springframework.boot.loader.launch.JarLauncher"]
