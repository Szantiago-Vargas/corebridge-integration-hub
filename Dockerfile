# syntax=docker/dockerfile:1

# ---- Build stage: Eclipse Temurin 17 JDK ----
FROM eclipse-temurin:17-jdk AS build
WORKDIR /app

# Warm the Maven cache first for faster rebuilds
COPY .mvn .mvn
COPY mvnw ./
COPY pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q -DskipTests dependency:go-offline

# Compile + package (skip tests; CI runs ./mvnw clean verify separately)
COPY src ./src
RUN ./mvnw -B -q clean package -DskipTests

# ---- Runtime stage: Eclipse Temurin 17 JRE ----
FROM eclipse-temurin:17-jre AS runtime
WORKDIR /app

ENV JAVA_OPTS="" \
    SPRING_PROFILES_ACTIVE=default

# Non-root user
RUN addgroup --system --gid 1001 spring \
    && adduser --system --uid 1001 --ingroup spring spring

COPY --from=build --chown=spring:spring /app/target/*.jar app.jar

USER spring:spring
EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
