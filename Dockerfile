# Stage 1: build the WAR
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B dependency:go-offline
COPY src ./src
# maven.test.skip also skips the COMPILATION of src/test: the image never depends on the tests (run them with `mvn test`)
RUN mvn -B clean package -Dmaven.test.skip=true

# Stage 2: run on Payara Micro
FROM payara/micro:6.2023.12-jdk17
USER root
RUN mkdir -p /opt/payara/data && chown -R payara:payara /opt/payara/data
USER payara
WORKDIR /opt/payara
COPY --from=build /app/target/payments-service.war /opt/payara/deployments/
EXPOSE 8085
CMD ["--deploymentDir", "/opt/payara/deployments", "--port", "8085"]


# docker rm -f payments

# docker run -d --name payments -p 8085:8085 \
#   -v payments-data:/opt/payara/data \
#   -e GATEWAY_URL=http://host.docker.internal:8080 \
#   -e SERVICE_ADDRESS=http://127.0.0.1:8085 \
#   -e ORDERS_SERVICE_URL=http://host.docker.internal:8083/api/orders \
#   -e RABBITMQ_HOST=host.docker.internal \
#   payments-service:1.1.0