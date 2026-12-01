package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.execution.ExecutionRepository;
import io.catalogx.server.runtime.*;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/api/v1/execution")
@SaCheckLogin
public class ExecutionController {
    @Inject private io.catalogx.core.CatalogRepository catalog;
    @Inject private ExecutionProfiles profiles;
    @Inject private ManagedQueryService queries;
    @Inject private CurrentRequest request;

    @Post
    @Mapping("/preview")
    public ExecutionProfiles.Preview preview(Context context) {
        var input = RequestBody.read(context, PreviewInput.class);
        var actor = request.actor();
        String workspace = request.workspace();
        profiles.authorize(actor, workspace);
        var asset =
                catalog.asset(workspace, io.catalogx.core.Checks.id(input.assetId()))
                        .orElseThrow(io.catalogx.core.DomainException::missing);
        return profiles.preview(actor, workspace, input.profileId(), asset);
    }

    public record PreviewInput(String assetId, String profileId) {}

    @Get
    @Mapping("/profiles")
    public PageSlice<ExecutionRepository.Profile> profiles(Integer page, Integer size) {
        return profiles.list(request.actor(), request.workspace(), page(page), size(size));
    }

    @Post
    @Mapping("/profiles")
    public ExecutionRepository.Profile create(Context context) {
        var input = RequestBody.read(context, ProfileInput.class);
        var result =
                profiles.create(
                        request.actor(),
                        request.workspace(),
                        input.name(),
                        input.catalogConnectionId(),
                        input.queryConnectionId(),
                        input.metalake(),
                        input.catalog(),
                        input.queryCatalog(),
                        input.sourceSchema());
        context.status(201);
        return result;
    }

    @Post
    @Mapping("/profiles/{id}/apply")
    public ExecutionRepository.Profile apply(String id, Long version) {
        return profiles.apply(request.actor(), request.workspace(), id, version);
    }

    @Post
    @Mapping("/profiles/{id}/revoke")
    public ExecutionRepository.Profile revoke(String id, Long version) {
        String workspace = request.workspace();
        var result = profiles.revoke(request.actor(), workspace, id, version);
        queries.revokeProfile(workspace, id);
        return result;
    }

    @Get
    @Mapping("/runs")
    public PageSlice<ExecutionRepository.Run> history(
            Integer page, Integer size, String state, String since) {
        return queries.history(
                request.actor(), request.workspace(), page(page), size(size), state, since);
    }

    @Post
    @Mapping("/runs")
    public ExecutionRepository.Run submit(Context context) {
        var input = RequestBody.read(context, RunInput.class);
        var run =
                queries.submit(
                        request.actor(),
                        request.workspace(),
                        input.profileId(),
                        input.sql(),
                        input.mode(),
                        input.maxRows(),
                        request.authVersion(),
                        input.additionalProfileIds());
        context.status(202);
        return run;
    }

    @Get
    @Mapping("/runs/{id}")
    public ExecutionRepository.Run get(String id) {
        return queries.get(request.actor(), request.workspace(), id);
    }

    @Delete
    @Mapping("/runs/{id}")
    public ExecutionRepository.Run cancel(String id) {
        return queries.cancel(request.actor(), request.workspace(), id);
    }

    @Get
    @Mapping("/runs/{id}/results")
    public QueryService.ResultPage page(String id, Integer page, Integer size) {
        return queries.page(request.actor(), request.workspace(), id, page(page), size(size));
    }

    @Get
    @Mapping("/runs/{id}/download")
    public void download(Context context, String id) throws java.io.IOException {
        var actor = request.actor();
        String workspace = request.workspace();
        var run = queries.readable(actor, workspace, id);
        try (var input = queries.download(actor, workspace, id)) {
            byte[] buffer = new byte[256 * 1024];
            int count = input.read(buffer);
            queries.requireDownloadAccess(run);
            context.contentType("text/csv; charset=UTF-8");
            context.headerSet(
                    "Content-Disposition",
                    "attachment; filename=\"catalogx-" + io.catalogx.core.Checks.id(id) + ".csv\"");
            context.headerSet("Cache-Control", "no-store, no-transform");
            context.headerSet("X-Content-SHA256", run.sha256());
            context.headerSet("Content-Length", Long.toString(run.byteCount()));
            context.headerSet("X-Result-Bytes", Long.toString(run.byteCount()));
            var output = context.outputStream();
            if (count != -1) {
                output.write(buffer, 0, count);
                context.flush();
            }
            while ((count = input.read(buffer)) != -1) {
                queries.requireDownloadAccess(run);
                output.write(buffer, 0, count);
            }
        } catch (java.io.IOException | RuntimeException error) {
            if (!context.isHeadersSent()) throw error;
            context.close();
        }
    }

    private static int page(Integer p) {
        return p == null ? 1 : p;
    }

    private static int size(Integer p) {
        return p == null ? 20 : p;
    }

    public record ProfileInput(
            String name,
            String catalogConnectionId,
            String queryConnectionId,
            String metalake,
            String catalog,
            String queryCatalog,
            String sourceSchema) {}

    public record RunInput(
            String profileId,
            String sql,
            String mode,
            Long maxRows,
            java.util.List<String> additionalProfileIds) {
        @Override
        public String toString() {
            return "ManagedRunInput[REDACTED]";
        }
    }
}
