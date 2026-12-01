FROM eclipse-temurin@sha256:0b99b3376fbb50dbf9c0af8535fdd5b8eb0d3fdfc8b1e4967f383b6919f6901a
WORKDIR /opt/lance-worker
COPY backend/catalogx-lance-worker/build/install/catalogx-lance-worker/ ./
RUN chmod +x bin/catalogx-lance-worker
USER 10001:10001
EXPOSE 5190
ENTRYPOINT ["/opt/lance-worker/bin/catalogx-lance-worker"]
