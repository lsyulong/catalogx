FROM flink:2.1.1-scala_2.12-java17@sha256:ec5447bfafbce908b89b8c7d22a6cfecf3c20ec17390855a203323f8344835af AS flink
FROM gradle:8.2-jdk17@sha256:16ef1894635126ef2040faa8c042c479b992b5167a976be7a2dc82e389712a94 AS build
USER root
WORKDIR /build
COPY --from=flink /opt/flink/lib/ /opt/flink/lib/
COPY --from=flink /opt/flink/opt/flink-table-planner_2.12-2.1.1.jar /opt/flink/lib/
COPY src/ src/
RUN rm /opt/flink/lib/flink-table-planner-loader-2.1.1.jar \
    && javac --release 17 -cp '/opt/flink/lib/*' -d classes src/io/catalogx/flink/*.java \
    && jar --create --file catalogx-flink-lineage.jar -C classes .

FROM flink
USER root
RUN rm /opt/flink/lib/flink-table-planner-loader-2.1.1.jar \
    && mv /opt/flink/opt/flink-table-planner_2.12-2.1.1.jar /opt/flink/lib/
COPY --from=build /build/catalogx-flink-lineage.jar /opt/flink/catalogx-flink-lineage.jar
USER flink
ENTRYPOINT ["/opt/flink/bin/flink", "run", "-t", "local", "-c", "io.catalogx.flink.TrackedBatch", "/opt/flink/catalogx-flink-lineage.jar"]
