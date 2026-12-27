FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d AS build
WORKDIR /source
COPY kotlin/ kotlin/
RUN chmod +x kotlin/gradlew && kotlin/gradlew -p kotlin -PserverOnly :web:jsBrowserDistribution :backend:installDist :tools:installDist --no-daemon

FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b
LABEL org.opencontainers.image.source="https://github.com/mobimarkt/mobimarkt.github.io"
WORKDIR /app
COPY --from=build /source/kotlin/backend/build/install/backend/ /app/backend/
COPY --from=build /source/kotlin/web/build/dist/js/productionExecutable/ /app/web/
COPY --from=build /source/kotlin/tools/build/install/tools/ /app/tools/
RUN mkdir -p /data && chown 10001:10001 /data
ENV MOBIMARKT_KTOR_HOST=0.0.0.0 MOBIMARKT_KTOR_PORT=8180 MOBIMARKT_WEB_ROOT=/app/web MOBIMARKT_DATA_DIR=/data JAVA_TOOL_OPTIONS=-Djava.awt.headless=true
USER 10001:10001
EXPOSE 8180
CMD ["/app/backend/bin/backend"]
