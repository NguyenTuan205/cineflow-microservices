FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /workspace

COPY pom.xml .
COPY common-events/pom.xml common-events/pom.xml
COPY api-gateway/pom.xml api-gateway/pom.xml
COPY auth-service/pom.xml auth-service/pom.xml
COPY showtime-service/pom.xml showtime-service/pom.xml
COPY booking-service/pom.xml booking-service/pom.xml
COPY payment-service/pom.xml payment-service/pom.xml
COPY notification-service/pom.xml notification-service/pom.xml
COPY e2e-tests/pom.xml e2e-tests/pom.xml

COPY common-events/src common-events/src
COPY notification-service/src notification-service/src

RUN mvn -pl notification-service -am package -DskipTests -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S cineflow && adduser -S cineflow -G cineflow
COPY --from=builder /workspace/notification-service/target/notification-service-*-exec.jar app.jar
USER cineflow:cineflow
EXPOSE 8085
ENTRYPOINT ["java", "-jar", "app.jar"]
