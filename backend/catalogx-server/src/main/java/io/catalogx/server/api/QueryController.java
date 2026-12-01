package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.server.runtime.QueryService;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/api/v1/queries")
@SaCheckLogin
public class QueryController {
    @Inject private QueryService queries;
    @Inject private CurrentRequest request;

    @Post
    @Mapping("")
    public QueryService.Execution submit(Context context) {
        Input input = RequestBody.read(context, Input.class);
        var result =
                queries.submit(
                        request.actor(),
                        request.workspace(),
                        input.sql(),
                        input.maxRows() == null ? 500 : input.maxRows(),
                        request.authVersion());
        context.status(202);
        return result;
    }

    @Get
    @Mapping("/session")
    public io.catalogx.spi.QueryProvider.SessionStatus session() {
        return queries.session(request.actor(), request.workspace(), false, request.authVersion());
    }

    @Delete
    @Mapping("/session")
    public io.catalogx.spi.QueryProvider.SessionStatus release() {
        return queries.session(request.actor(), request.workspace(), true, request.authVersion());
    }

    @Get
    @Mapping("/{id}/export")
    public void csv(Context context, String id) {
        String csv = queries.csv(request.actor(), request.workspace(), id);
        context.contentType("text/csv; charset=UTF-8");
        context.headerSet(
                "Content-Disposition",
                "attachment; filename=\"catalogx-" + io.catalogx.core.Checks.id(id) + ".csv\"");
        context.output(csv);
    }

    @Get
    @Mapping("/{id}")
    public QueryService.Execution get(String id) {
        return queries.get(request.actor(), request.workspace(), id);
    }

    @Delete
    @Mapping("/{id}")
    public QueryService.Execution cancel(String id) {
        return queries.cancel(request.actor(), request.workspace(), id);
    }

    @Get
    @Mapping("/{id}/results")
    public QueryService.ResultPage results(String id, Integer page, Integer size) {
        return queries.results(
                request.actor(),
                request.workspace(),
                id,
                page == null ? 1 : page,
                size == null ? 50 : size);
    }

    public record Input(String sql, Integer maxRows) {
        @Override
        public String toString() {
            return "QueryInput[sql=REDACTED]";
        }
    }
}
