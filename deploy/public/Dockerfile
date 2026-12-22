# Everything in one container, for a public demo host. Data lasts only as long as the container.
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
RUN gradle --no-daemon :core:bootJar :core:dataset

FROM eclipse-temurin:25-jdk-noble
RUN apt-get update && apt-get install -y --no-install-recommends postgresql python3-venv curl \
 && curl -fsSL https://archive.apache.org/dist/kafka/4.4.0/kafka_2.13-4.4.0.tgz | tar xz -C /opt && mv /opt/kafka_2.13-4.4.0 /opt/kafka
RUN useradd --create-home --uid 1000 keel
WORKDIR /app
COPY fraud/requirements.txt fraud/
RUN python3 -m venv /app/venv && /app/venv/bin/pip install --no-cache-dir -r fraud/requirements.txt
COPY fraud/service.py fraud/train.py fraud/
COPY --from=build /src/fraud/data fraud/data
RUN mkdir docs && /app/venv/bin/python fraud/train.py && rm -rf fraud/data
COPY --from=build /src/core/build/libs/core.jar app.jar
COPY deploy/public/start.sh .
RUN chmod +x start.sh && mkdir data && chown -R keel /app
USER keel
EXPOSE 7860
CMD ["./start.sh"]
