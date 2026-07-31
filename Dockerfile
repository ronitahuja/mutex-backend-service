FROM maven:3.9.6-eclipse-temurin-21 AS build

WORKDIR /workspace

COPY main/pom.xml ./pom.xml
COPY main/.mvn ./.mvn
COPY main/mvnw ./mvnw
RUN chmod +x ./mvnw \
    && ./mvnw -B -q -DskipTests dependency:go-offline

COPY main/src ./src
RUN ./mvnw -B -DskipTests package

FROM eclipse-temurin:21-jre-jammy AS java-runtime

# MCP stdio servers are configured to run through node/npx or Python. Use the
# official Node runtime as the final base and copy the Java 21 runtime into it
# so those commands are available to the non-root application process.
FROM node:22-bookworm-slim

ENV JAVA_HOME=/opt/java/openjdk
ENV PATH="${JAVA_HOME}/bin:${PATH}"

COPY --from=java-runtime /opt/java/openjdk /opt/java/openjdk

WORKDIR /app

RUN apt-get update \
    && apt-get install --yes --no-install-recommends \
        ca-certificates \
        python3 \
        tini \
    && ln -s /usr/bin/python3 /usr/local/bin/python \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 mutex \
    && useradd --uid 10001 --gid mutex --create-home \
        --shell /usr/sbin/nologin mutex

COPY --from=build --chown=mutex:mutex \
    /workspace/target/main-0.0.1-SNAPSHOT.jar /app/app.jar

EXPOSE 8080

USER mutex

ENTRYPOINT ["/usr/bin/tini", "--", "java", "-jar", "/app/app.jar"]
