package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.analysis.*;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.Map;

@Controller
@Mapping("/api/v1/analyses")
@SaCheckLogin
public class AnalysisController {
    @Inject private AnalysisService analyses;
    @Inject private CurrentRequest request;
    @Inject private io.catalogx.core.CatalogRepository assets;
    @Inject private io.catalogx.core.governance.GovernanceService governance;
    @Inject private io.catalogx.server.runtime.ExecutionProfiles profiles;

    @Get
    @Mapping("/completions")
    public java.util.List<Completion> completions(String profileId) {
        var actor = request.actor();
        String workspace = request.workspace();
        var profile =
                profileId == null || profileId.isBlank()
                        ? null
                        : profiles.profile(actor, workspace, profileId);
        java.util.List<Completion> result = new java.util.ArrayList<>();
        for (var asset : governance.search(actor, workspace, "", 1, 100).items()) {
            if (!java.util.Set.of("TABLE", "VIEW").contains(asset.kind())) continue;
            String table = asset.qualifiedName();
            if (profile != null) {
                String prefix = "gravitino+instance://" + profile.catalogConnectionId() + "/";
                if (!asset.source().startsWith(prefix)) continue;
                String[] parts = asset.source().substring(prefix.length()).split("/", -1);
                if (parts.length != 5 || !parts[3].equals("table")) continue;
                try {
                    for (int i = 0; i < parts.length; i++)
                        parts[i] =
                                java.net.URLDecoder.decode(
                                        parts[i], java.nio.charset.StandardCharsets.UTF_8);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (!parts[0].equals(profile.metalake()) || !parts[1].equals(profile.catalog()))
                    continue;
                var mapped = profiles.completionTable(profile, parts[2], parts[4]);
                if (mapped.isEmpty()) continue;
                table = mapped.get();
            }
            var metadata = governance.profile(actor, workspace, asset.id()).metadata();
            java.util.List<String> columns = new java.util.ArrayList<>();
            if (metadata.get("columns") instanceof java.util.List<?> fields)
                for (var value : fields) {
                    if (value instanceof java.util.Map<?, ?> field
                            && field.get("name") instanceof String name
                            && columns.size() < 100) columns.add(name);
                }
            result.add(new Completion(table, columns));
        }
        return result;
    }

    public record Completion(String table, java.util.List<String> columns) {}

    @Get
    @Mapping("/bindings")
    public java.util.List<AnalysisRepository.Binding> bindings() {
        return analyses.bindings(request.actor(), request.workspace());
    }

    @Post
    @Mapping("/bindings")
    public AnalysisRepository.Binding bind(Context context) {
        var input = RequestBody.read(context, BindingInput.class);
        context.status(201);
        return bind(input, null);
    }

    @Put
    @Mapping("/bindings/{id}")
    public AnalysisRepository.Binding binding(Context context, String id) {
        return bind(RequestBody.read(context, BindingInput.class), id);
    }

    private AnalysisRepository.Binding bind(BindingInput input, String id) {
        return analyses.bind(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.metalake(),
                input.catalog(),
                input.queryCatalog());
    }

    @Delete
    @Mapping("/bindings/{id}")
    public Object unbind(String id, Long version) {
        analyses.unbind(request.actor(), request.workspace(), id, version);
        return Map.of("deleted", true);
    }

    @Post
    @Mapping("/preview")
    public AnalysisService.Preview preview(Context context) {
        var input = RequestBody.read(context, PreviewInput.class);
        return analyses.preview(
                request.actor(),
                request.workspace(),
                input.assetId(),
                input.maxRows() == null ? 100 : input.maxRows(),
                assets);
    }

    public record BindingInput(
            String metalake, String catalog, String queryCatalog, Long version) {}

    public record PreviewInput(String assetId, Integer maxRows) {}

    @Get
    @Mapping("/history")
    public PageSlice<AnalysisRepository.Run> history(
            String search, String state, Integer page, Integer size) {
        return analyses.history(
                request.actor(),
                request.workspace(),
                search,
                state,
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Get
    @Mapping("/saved")
    public PageSlice<AnalysisRepository.Saved> list(String search, Integer page, Integer size) {
        return analyses.saved(
                request.actor(),
                request.workspace(),
                search,
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Post
    @Mapping("/saved")
    public AnalysisRepository.Saved create(Context context) {
        var input = RequestBody.read(context, Input.class);
        context.status(201);
        return save(input, null);
    }

    @Put
    @Mapping("/saved/{id}")
    public AnalysisRepository.Saved update(Context context, String id) {
        return save(RequestBody.read(context, Input.class), id);
    }

    @Delete
    @Mapping("/saved/{id}")
    public Object delete(String id, Long version) {
        analyses.delete(request.actor(), request.workspace(), id, version);
        return Map.of("deleted", true);
    }

    private AnalysisRepository.Saved save(Input input, String id) {
        return analyses.save(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.name(),
                input.sql(),
                input.maxRows() == null ? 500 : input.maxRows());
    }

    public record Input(String name, String sql, Integer maxRows, Long version) {
        @Override
        public String toString() {
            return "AnalysisInput[payload=REDACTED]";
        }
    }
}
