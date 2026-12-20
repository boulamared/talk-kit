FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:21-jre
# take the OS fixes published since the base image was built, so a known fix is never waiting on a base refresh
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/target/talk-live.jar .
RUN mkdir /data && chown 10001 /data
USER 10001
CMD ["java", "-jar", "talk-live.jar"]
