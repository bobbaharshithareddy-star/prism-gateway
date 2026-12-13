# Build context: repository root (see docker-compose.yml)
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build/backend
COPY backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY backend/src ./src
COPY data /build/data
# Unit tests run here too (they read ../data); skip with --build-arg SKIP_TESTS=true
ARG SKIP_TESTS=false
RUN mvn -q -B package -DskipTests=${SKIP_TESTS}

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 prism
COPY --from=build /build/backend/target/prism-gateway.jar /app/prism-gateway.jar
COPY data /app/data
ENV PRISM_DATA_DIR=/app/data \
    TZ=UTC \
    JAVA_OPTS="-XX:MaxRAMPercentage=75"
USER prism
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/prism-gateway.jar"]
