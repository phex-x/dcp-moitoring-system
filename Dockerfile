FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY services ./services
COPY gateway ./gateway
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl services/auth-service,services/monitoring-service,services/ecology-service,gateway/api-gateway -DskipTests package spring-boot:repackage

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl openssl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g 10001 dcp \
    && useradd -u 10001 -g dcp -M dcp
WORKDIR /app
COPY --from=build /build/services/auth-service/target/auth-service-*.jar /app/auth.jar
COPY --from=build /build/services/monitoring-service/target/monitoring-service-*.jar /app/monitoring.jar
COPY --from=build /build/services/ecology-service/target/ecology-service-*.jar /app/ecology.jar
COPY --from=build /build/gateway/api-gateway/target/api-gateway-*.jar /app/gateway.jar
COPY infrastructure/demo/init-keys.sh /app/init-keys.sh
USER dcp
ENTRYPOINT ["java", "-jar"]
CMD ["/app/gateway.jar"]
