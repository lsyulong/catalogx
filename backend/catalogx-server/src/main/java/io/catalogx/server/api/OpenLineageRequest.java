package io.catalogx.server.api;

import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.governance.GovernanceRepository.ColumnDependency;
import io.catalogx.core.governance.GovernanceRepository.DatasetRef;
import io.catalogx.core.governance.GovernanceRepository.Edge;
import io.catalogx.core.governance.GovernanceRepository.LineageDatasets;
import io.catalogx.core.governance.GovernanceRepository.LineageRun;
import io.catalogx.core.governance.GovernanceService;
import io.catalogx.core.identity.Actor;

import org.noear.solon.core.handle.Context;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class OpenLineageRequest {
    private OpenLineageRequest() {}

    static List<Edge> ingest(
            Context context, GovernanceService service, Actor actor, String workspace) {
        var event = RequestBody.read(context, Event.class);
        if (event.run() == null || event.job() == null)
            throw DomainException.invalid("OpenLineage 运行与作业信息不能为空");
        Checks.text(event.producer(), "事件生产者", 1000);
        Checks.text(event.schemaURL(), "事件协议", 1000);
        var inputs = datasets(event.inputs());
        var outputs = datasets(event.outputs());
        var result =
                service.ingestOpenLineage(
                        actor,
                        workspace,
                        event.eventType(),
                        new LineageRun(
                                event.run().runId(),
                                event.job().namespace(),
                                event.job().name(),
                                time(event.eventTime())),
                        new LineageDatasets(
                                inputs.stream().map(OpenLineageRequest::ref).toList(),
                                outputs.stream().map(OpenLineageRequest::ref).toList(),
                                "START".equals(event.eventType())
                                                || "COMPLETE".equals(event.eventType())
                                        ? columns(outputs)
                                        : List.of()));
        context.status(201);
        return result;
    }

    private static List<Dataset> datasets(List<Dataset> values) {
        if (values == null) return List.of();
        if (values.size() > 64 || values.stream().anyMatch(java.util.Objects::isNull))
            throw DomainException.invalid("OpenLineage 数据集无效或超出上限");
        return values;
    }

    private static DatasetRef ref(Dataset value) {
        return new DatasetRef(value.namespace(), value.name());
    }

    private static List<ColumnDependency> columns(List<Dataset> outputs) {
        List<ColumnDependency> result = new ArrayList<>();
        for (var output : outputs) {
            if (output.facets() == null || !output.facets().containsKey("columnLineage")) continue;
            var facet = object(output.facets().get("columnLineage"));
            if (!facet.containsKey("fields")) continue;
            var fields = object(facet.get("fields"));
            for (var entry : fields.entrySet()) {
                if (!(entry.getKey() instanceof String target)
                        || !(object(entry.getValue()).get("inputFields")
                                instanceof List<?> references)) throw invalidColumns();
                for (Object reference : references) {
                    if (result.size() == 1024) throw DomainException.invalid("列级血缘关系超出上限");
                    var input = object(reference);
                    if (!(input.get("namespace") instanceof String namespace)
                            || !(input.get("name") instanceof String name)
                            || !(input.get("field") instanceof String field))
                        throw invalidColumns();
                    result.add(
                            new ColumnDependency(
                                    new DatasetRef(namespace, name), ref(output), field, target));
                }
            }
        }
        return result;
    }

    private static Map<?, ?> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw invalidColumns();
        return map;
    }

    private static DomainException invalidColumns() {
        return DomainException.invalid("OpenLineage 列级血缘结构无效");
    }

    private static OffsetDateTime time(String value) {
        if (value == null) throw DomainException.invalid("时间须为带时区的 ISO 8601 格式");
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException error) {
            throw DomainException.invalid("时间须为带时区的 ISO 8601 格式");
        }
    }

    record Run(String runId, Map<String, Object> facets) {}

    record Job(String namespace, String name, Map<String, Object> facets) {}

    record Dataset(
            String namespace,
            String name,
            Map<String, Object> facets,
            Map<String, Object> inputFacets,
            Map<String, Object> outputFacets) {}

    record Event(
            String eventType,
            String eventTime,
            Run run,
            Job job,
            List<Dataset> inputs,
            List<Dataset> outputs,
            String producer,
            String schemaURL) {}
}
