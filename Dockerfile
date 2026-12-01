# Build stage: the reviewer needs only Docker, not a JDK. The Gradle cache survives between builds.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
COPY src src
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon -x test \
    && cp "$(find build/libs -name '*.jar' ! -name '*-plain.jar')" /src/app.jar

# Runtime stage: a JRE and the jar only.
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 wealthsearch
COPY --from=build /src/app.jar app.jar
USER wealthsearch
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
