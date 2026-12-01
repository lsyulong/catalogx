FROM eclipse-temurin@sha256:0b99b3376fbb50dbf9c0af8535fdd5b8eb0d3fdfc8b1e4967f383b6919f6901a
WORKDIR /opt/catalogx
COPY backend/catalogx-server/build/install/catalogx-server/ ./
RUN chmod +x bin/catalogx-server && mkdir -p logs results && chown 10001:10001 logs results
USER 10001:10001
EXPOSE 5188
ENTRYPOINT ["/opt/catalogx/bin/catalogx-server"]
