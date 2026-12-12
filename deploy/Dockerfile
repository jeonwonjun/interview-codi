FROM eclipse-temurin:25-jre AS api
WORKDIR /app
RUN mkdir /recordings && chown 10001:10001 /recordings
COPY backend/build/libs/backend-0.0.1-SNAPSHOT.jar /app/server.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/server.jar"]

FROM caddy:2-alpine AS web
COPY deploy/Caddyfile /etc/caddy/Caddyfile
COPY frontend/dist/ /srv/
