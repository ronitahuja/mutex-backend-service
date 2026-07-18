FROM maven:3.9.6-eclipse-temurin-21-alpine AS build
WORKDIR /app
CPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
