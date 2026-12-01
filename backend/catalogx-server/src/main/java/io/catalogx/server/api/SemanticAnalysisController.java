package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.DomainException;
import io.catalogx.core.execution.ExecutionRepository;
import io.catalogx.server.runtime.SemanticAnalysis;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.List;

@Controller
@Mapping("/api/v1/semantic")
@SaCheckLogin
public class SemanticAnalysisController {
    @Inject private SemanticAnalysis semantic;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("/schemas")
    public List<String> schemas(String profileId) {
        return semantic.schemas(request.actor(), request.workspace(), profileId);
    }

    @Get
    @Mapping("/models")
    public List<String> models(String profileId, String schema) {
        return semantic.models(request.actor(), request.workspace(), profileId, schema);
    }

    @Get
    @Mapping("/model")
    public Object model(String profileId, String schema, String model) {
        return semantic.model(request.actor(), request.workspace(), profileId, schema, model);
    }

    @Post
    @Mapping("/plan")
    public SemanticAnalysis.Plan plan(Context context) {
        return semantic.plan(
                request.actor(),
                request.workspace(),
                RequestBody.read(context, SemanticAnalysis.Question.class));
    }

    @Post
    @Mapping("/turn")
    public SemanticAnalysis.TurnDraft turn(Context context) {
        var draft =
                semantic.turn(
                        request.actor(),
                        request.workspace(),
                        RequestBody.read(context, SemanticAnalysis.TurnInput.class));
        request.actor();
        return draft;
    }

    @Get
    @Mapping("/runs/{id}/source")
    public ExecutionRepository.SemanticSource source(String id) {
        return semantic.source(request.actor(), request.workspace(), id);
    }

    @Post
    @Mapping("/runs")
    public ExecutionRepository.Run run(Context context) {
        var input = RequestBody.read(context, RunInput.class);
        if (input.question() == null) throw DomainException.invalid("请提供查询问题");
        var run =
                semantic.run(
                        request.actor(),
                        request.workspace(),
                        input.question(),
                        input.fingerprint(),
                        request.authVersion());
        context.status(202);
        return run;
    }

    public record RunInput(SemanticAnalysis.Question question, String fingerprint) {}
}
