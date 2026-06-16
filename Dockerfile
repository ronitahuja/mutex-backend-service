# ---------------------------------------------------------
# Stage 1: Build the application using Maven
# ---------------------------------------------------------
FROM maven:3.9.6-eclipse-temurin-21-alpine AS build

# Set the working directory inside the container
WORKDIR /app

# Copy the pom.xml and source code into the build container
COPY main/pom.xml ./main/pom.xml
COPY main/src ./main/src

# Move into the main project directory and build the JAR
WORKDIR /app/main
# We skip tests here to speed up the docker build, assuming tests are run in CI
RUN mvn clean package -DskipTests

# ---------------------------------------------------------
# Stage 2: Create the minimal production image
# ---------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine

# Create a non-root user for security
RUN addgroup -S spring && adduser -S spring -G spring
USER spring:spring

# Set the working directory in the final image
WORKDIR /app

# Copy the built JAR file from the build stage
# The artifact name will likely be main-0.0.1-SNAPSHOT.jar based on the pom.xml
COPY --from=build /app/main/target/*.jar app.jar

# Expose the port your backend runs on
EXPOSE 8080

# Command to run the application
ENTRYPOINT ["java", "-jar", "app.jar"]
