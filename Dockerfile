FROM ghcr.io/cirruslabs/flutter:3.50.4 AS frontend
WORKDIR /build/client
COPY client/pubspec.* ./
RUN flutter pub get --enforce-lockfile
COPY client/lib lib
COPY client/web web
COPY client/assets assets
RUN flutter build web --no-pub --release --no-web-resources-cdn

FROM dart:3.14.4 AS backend
WORKDIR /build/server
COPY server/pubspec.* ./
RUN dart pub get --enforce-lockfile
COPY server/bin bin
COPY server/lib lib
RUN dart compile exe bin/server.dart -o /server && dart compile exe bin/probe.dart -o /probe

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates
WORKDIR /app
COPY --from=backend /server /probe ./
COPY --from=frontend /build/client/build/web web
COPY server/sql sql
COPY client/assets/*.json /app/catalog/
ENV MOBIMARKT_CATALOG_DIR=/app/catalog
ENV MOBIMARKT_WEB_ROOT=/app/web MOBIMARKT_BIND=0.0.0.0 MOBIMARKT_DATA_DIR=/data
RUN mkdir -p /data && chown 10001 /data
USER 10001
EXPOSE 8180
ENTRYPOINT ["/app/server"]