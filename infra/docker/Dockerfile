# syntax=docker/dockerfile:1.7

# ---- Compilación: una sola vez para todos los servicios ----
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml ./
COPY services ./services
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -Dmaven.test.skip=true package

# ---- Base de ejecución ----
FROM eclipse-temurin:21-jre AS runtime
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --create-home --uid 10001 app
WORKDIR /app
USER app
ENTRYPOINT ["java", "-jar", "app.jar"]

# ---- Un destino por servicio ----
FROM runtime AS eureka-server
COPY --from=builder --chown=app:app /build/services/eureka-server/target/*.jar app.jar
EXPOSE 8761

FROM runtime AS api-gateway
COPY --from=builder --chown=app:app /build/services/api-gateway/target/*.jar app.jar
EXPOSE 8080

FROM runtime AS identity-service
COPY --from=builder --chown=app:app /build/services/identity-service/target/*.jar app.jar
EXPOSE 8081

FROM runtime AS catalog-service
COPY --from=builder --chown=app:app /build/services/catalog-service/target/*.jar app.jar
EXPOSE 8083

FROM runtime AS inventory-service
COPY --from=builder --chown=app:app /build/services/inventory-service/target/*.jar app.jar
EXPOSE 8084

FROM runtime AS sales-service
COPY --from=builder --chown=app:app /build/services/sales-service/target/*.jar app.jar
EXPOSE 8085