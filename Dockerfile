FROM node:24-slim AS console
WORKDIR /src/console
COPY console/package*.json ./
RUN npm ci
COPY console ./
RUN npm run build

FROM gradle:9-jdk25 AS build
WORKDIR /src
COPY settings.gradle ./
COPY core ./core
COPY --from=console /src/core/src/main/resources/static ./core/src/main/resources/static
RUN gradle --no-daemon :core:bootJar

FROM eclipse-temurin:25-jre
RUN useradd --system keel
USER keel
COPY --from=build /src/core/build/libs/core.jar /app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
