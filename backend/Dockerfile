# Один образ, три процесса с APP_ROLE=api/worker/projector. Это облегчает развёртывание.
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B package -DskipTests
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN mkdir /logs && chmod 777 /logs
COPY --from=build /src/target/foodlab-1.0.0.jar app.jar
USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+UseG1GC"
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]
