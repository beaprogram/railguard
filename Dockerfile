FROM node:24.22.1-alpine AS frontend
WORKDIR /workspace/frontend
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM maven:3.9.12-eclipse-temurin-21@sha256:c3c9d3ac4ce8431a3995c0318b8d390f448e693dd4fabc16e9b68d2e1f3d7b46 AS maven

FROM eclipse-temurin:21-jdk-noble@sha256:dc333cdac241f073941f043792f2a2f9b790bfe7cd98ef2843c08880986708de AS backend
COPY --from=maven /usr/share/maven /opt/maven
ENV PATH="/opt/maven/bin:${PATH}"
WORKDIR /workspace
COPY pom.xml ./
COPY db/ db/
COPY gateway/ gateway/
COPY payment-intake/ payment-intake/
COPY limits-service/ limits-service/
COPY archive-service/ archive-service/
COPY --from=frontend /workspace/frontend/dist/railguard/browser/ gateway/src/main/resources/static/
RUN mvn --batch-mode --no-transfer-progress package

FROM eclipse-temurin:21-jre-noble@sha256:54999a956a8bf8be9af0052790a6a832bf91a62fad3199fd194c3cc28057fc62
WORKDIR /app
COPY --from=backend /workspace/gateway/target/gateway-0.1.0-SNAPSHOT.jar gateway.jar
COPY --from=backend /workspace/payment-intake/target/payment-intake-0.1.0-SNAPSHOT.jar payment-intake.jar
COPY --from=backend /workspace/limits-service/target/limits-service-0.1.0-SNAPSHOT.jar limits-service.jar
COPY --from=backend /workspace/archive-service/target/archive-service-0.1.0-SNAPSHOT.jar archive-service.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=55", "-XX:ActiveProcessorCount=2", "-jar"]
CMD ["/app/gateway.jar"]
