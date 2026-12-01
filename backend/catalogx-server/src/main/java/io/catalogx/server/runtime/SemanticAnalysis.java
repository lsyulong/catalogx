package io.catalogx.server.runtime;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.execution.ExecutionRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.MetadataProvider;
import io.catalogx.spi.ProviderCallException;
import io.catalogx.spi.ProviderException;

import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

@Component
public class SemanticAnalysis {
    private static final ObjectMapper CANONICAL_JSON =
            new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final TurnDraft CLARIFY = new TurnDraft("CLARIFY", null, null, null);
    private static final Pattern GROUPING_REQUEST =
            Pattern.compile(
                    "按|分组|分布|拆[开分]|各|每|维度|\\b(?:by|per|each|across|group(?:ed|ing)?|break\\s*down)\\b",
                    Pattern.CASE_INSENSITIVE);

    @Inject private ExecutionProfiles profiles;
    @Inject private ConnectionRuntime runtime;
    @Inject private ManagedQueryService queries;
    @Inject private CatalogRepository catalog;
    @Inject private ExecutionRepository execution;
    @Inject private SemanticModelClient agent;

    public record Question(
            String profileId,
            String schema,
            String model,
            String question,
            String dimension,
            Ratio ratio) {
        @Override
        public String toString() {
            return "SemanticQuestion[REDACTED]";
        }
    }

    public record Filter(String field, String operator, String value) {}

    public record Ratio(Filter scope, Filter subset) {}

    public record Plan(
            String model,
            String metric,
            String description,
            String source,
            String assetId,
            String sql,
            String fingerprint,
            String definitionHash,
            String expression,
            String scope,
            String subset,
            long profileVersion) {}

    public record Selection(String metric, String dimension) {}

    public record TurnInput(
            String profileId, String schema, String model, String question, Selection previous) {
        @Override
        public String toString() {
            return "SemanticTurnInput[REDACTED]";
        }
    }

    public record TurnDraft(String status, Selection selection, Question question, Plan plan) {}

    public List<String> schemas(Actor actor, String workspace, String id) {
        var profile = ready(actor, workspace, id);
        var names = identifiers(invoke(actor, workspace, profile, "listSchemas", null, null));
        return profile.sourceSchema().isEmpty()
                ? names
                : names.stream().filter(profile.sourceSchema()::equals).toList();
    }

    public List<String> models(Actor actor, String workspace, String id, String schema) {
        var profile = ready(actor, workspace, id);
        return identifiers(invoke(actor, workspace, profile, "listSemanticModels", schema, null));
    }

    public Object model(Actor actor, String workspace, String id, String schema, String model) {
        var profile = ready(actor, workspace, id);
        return SemanticSql.summarize(
                load(actor, workspace, profile, schema, model),
                agent.available(),
                profile.catalog(),
                profile.sourceSchema());
    }

    public Plan plan(Actor actor, String workspace, Question input) {
        if (input == null) throw DomainException.invalid("请提供查询问题");
        var profile = ready(actor, workspace, input.profileId());
        String schema = Checks.text(input.schema(), "Schema", 128);
        String name = Checks.text(input.model(), "语义模型", 128);
        String question = Checks.text(input.question(), "问题", 200);
        String dimension = Checks.optionalText(input.dimension(), 128);
        var definition = load(actor, workspace, profile, schema, name);
        var compiled = SemanticSql.compile(definition, question, dimension, input.ratio());
        return plan(workspace, profile, schema, name, compiled, definitionHash(definition));
    }

    public TurnDraft turn(Actor actor, String workspace, TurnInput input) {
        var profile = ready(actor, workspace, input.profileId());
        String schema = Checks.text(input.schema(), "Schema", 128);
        String name = Checks.text(input.model(), "语义模型", 128);
        String question = Checks.text(input.question(), "问题", 200);
        if (!agent.available())
            throw new DomainException(503, "SEMANTIC_AGENT_DISABLED", "此部署未启用智能追问");
        var definition = load(actor, workspace, profile, schema, name);
        var options =
                SemanticSql.agentOptions(definition, profile.catalog(), profile.sourceSchema());
        if (options.isEmpty()) throw DomainException.invalid("此模型没有可用于智能追问的指标");
        var previous =
                input.previous() != null && allows(options, input.previous())
                        ? input.previous()
                        : new Selection("", "");
        var candidates = options.stream().filter(option -> option.mentionedIn(question)).toList();
        if (candidates.isEmpty()) {
            candidates =
                    options.stream()
                            .filter(option -> option.metric().equals(previous.metric()))
                            .toList();
        }
        if (candidates.isEmpty()) return CLARIFY;
        if (!GROUPING_REQUEST.matcher(question).find())
            candidates =
                    candidates.stream()
                            .map(
                                    option ->
                                            new SemanticSql.AgentMetric(
                                                    option.metric(), option.synonyms(), List.of()))
                            .toList();
        var selected = agent.resolve(question, candidates, previous);
        var current = profiles.ready(actor, workspace, profile.id(), profile.version());
        if (selected.metric().isEmpty()) return CLARIFY;
        if (!allows(candidates, selected)) throw SemanticModelClient.invalidReply();
        var canonical =
                new Question(
                        profile.id(), schema, name, selected.metric(), selected.dimension(), null);
        var compiled = SemanticSql.compile(definition, selected.metric(), selected.dimension());
        return new TurnDraft(
                "DRAFT",
                selected,
                canonical,
                plan(workspace, current, schema, name, compiled, definitionHash(definition)));
    }

    static boolean allows(List<SemanticSql.AgentMetric> options, Selection selected) {
        return selected.metric() != null
                && selected.dimension() != null
                && options.stream()
                        .anyMatch(
                                option ->
                                        option.metric().equals(selected.metric())
                                                && (selected.dimension().isEmpty()
                                                        || option.dimensions()
                                                                .contains(selected.dimension())));
    }

    private Plan plan(
            String workspace,
            ExecutionRepository.Profile profile,
            String schema,
            String name,
            SemanticSql.Compiled compiled,
            String definitionHash) {
        var source = compiled.source();
        if (!profile.catalog().equals(source.catalog()))
            throw DomainException.invalid("此指标的来源不在执行配置范围内");
        String table = profiles.semanticTable(profile, source.schema(), source.table());
        String sql = compiled.sql(table);
        String model = profile.metalake() + "." + profile.catalog() + "." + schema + "." + name;
        String qualified = source.qualified(profile.metalake());
        String asset = sourceAsset(workspace, profile, source, qualified);
        String fingerprint =
                hash(
                        List.of(
                                profile.id(),
                                Long.toString(profile.version()),
                                model,
                                compiled.metric(),
                                compiled.description(),
                                qualified,
                                definitionHash,
                                sql));
        return new Plan(
                model,
                compiled.metric(),
                compiled.description(),
                qualified,
                asset,
                sql,
                fingerprint,
                definitionHash,
                compiled.aggregate(),
                compiled.scope(),
                compiled.subset(),
                profile.version());
    }

    public ExecutionRepository.Run run(
            Actor actor, String workspace, Question question, String fingerprint, long revision) {
        var value = plan(actor, workspace, question);
        if (!value.fingerprint().equals(fingerprint))
            throw new DomainException(409, "SEMANTIC_PLAN_CHANGED", "模型或执行配置已变更，请重新生成 SQL 并确认");
        var evidence =
                new ExecutionRepository.SemanticSource(
                        value.model(),
                        value.metric(),
                        value.source(),
                        value.assetId(),
                        value.fingerprint(),
                        value.definitionHash(),
                        value.expression(),
                        value.scope(),
                        value.subset());
        return queries.submitSemantic(
                actor,
                workspace,
                question.profileId(),
                value.profileVersion(),
                value.sql(),
                evidence,
                revision);
    }

    public ExecutionRepository.SemanticSource source(Actor actor, String workspace, String id) {
        var run = queries.readable(actor, workspace, id);
        return execution
                .semanticSource(workspace, run.id(), actor.id())
                .orElseThrow(DomainException::missing);
    }

    private String sourceAsset(
            String workspace,
            ExecutionRepository.Profile profile,
            SemanticSql.Source source,
            String qualified) {
        String origin =
                "gravitino+instance://"
                        + profile.catalogConnectionId()
                        + "/"
                        + CatalogEntityService.segment(profile.metalake())
                        + "/"
                        + CatalogEntityService.segment(source.catalog())
                        + "/"
                        + CatalogEntityService.segment(source.schema());
        for (String kind : List.of("table", "view")) {
            String name = kind.equals("table") ? qualified : "view:" + qualified;
            String expected =
                    origin + "/" + kind + "/" + CatalogEntityService.segment(source.table());
            var match =
                    catalog.assetByQualifiedName(workspace, name)
                            .filter(asset -> expected.equals(asset.source()));
            if (match.isPresent()) return match.get().id();
        }
        return "";
    }

    private ExecutionRepository.Profile ready(Actor actor, String workspace, String id) {
        var profile = profiles.profile(actor, workspace, id);
        return profiles.ready(actor, workspace, id, profile.version());
    }

    private Map<?, ?> load(
            Actor actor,
            String workspace,
            ExecutionRepository.Profile profile,
            String schema,
            String model) {
        var value =
                SemanticSql.object(
                        invoke(
                                        actor,
                                        workspace,
                                        profile,
                                        "loadSemanticModel",
                                        Checks.text(schema, "Schema", 128),
                                        Checks.text(model, "语义模型", 128))
                                .get("semanticModel"));
        if (!model.strip().equals(value.get("name"))
                || !(value.get("definition") instanceof Map<?, ?>))
            throw new DomainException(502, "SEMANTIC_DEFINITION_INVALID", "来源未返回有效语义模型定义");
        return value;
    }

    private Map<String, Object> invoke(
            Actor actor,
            String workspace,
            ExecutionRepository.Profile profile,
            String operation,
            String schema,
            String model) {
        Map<String, String> path =
                new HashMap<>(Map.of("metalake", profile.metalake(), "catalog", profile.catalog()));
        if (!operation.equals("listSchemas")) {
            String name = Checks.text(schema, "Schema", 128);
            if (!profile.sourceSchema().isEmpty() && !profile.sourceSchema().equals(name))
                throw DomainException.denied();
            path.put("schema", name);
        }
        if (model != null) path.put("semanticModel", model);
        try (var lease = runtime.acquire(actor, workspace, profile.catalogConnectionId())) {
            if (!(lease.provider() instanceof MetadataProvider metadata))
                throw DomainException.invalid("来源连接不支持语义模型");
            return metadata.invoke(new MetadataProvider.Request(operation, path, Map.of(), null))
                    .document();
        } catch (ProviderCallException error) {
            throw new DomainException(error.status(), "SEMANTIC_CATALOG_ERROR", error.getMessage());
        } catch (ProviderException error) {
            throw new DomainException(503, "SEMANTIC_CATALOG_UNAVAILABLE", "无法读取语义目录，请检查来源服务与模型权限");
        }
    }

    private static List<String> identifiers(Map<?, ?> document) {
        return SemanticSql.objects(document.get("identifiers")).stream()
                .map(item -> SemanticSql.text(item.get("name")))
                .filter(name -> !name.isBlank())
                .distinct()
                .sorted()
                .toList();
    }

    static String definitionHash(Map<?, ?> model) {
        try {
            return hash(List.of(CANONICAL_JSON.writeValueAsString(model.get("definition"))));
        } catch (JsonProcessingException error) {
            throw new DomainException(502, "SEMANTIC_DEFINITION_INVALID", "无法校验来源语义模型定义");
        }
    }

    private static String hash(List<String> parts) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                digest.update(
                        java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
