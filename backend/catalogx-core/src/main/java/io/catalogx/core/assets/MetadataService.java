package io.catalogx.core.assets;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.*;

public final class MetadataService {
    private final ProviderRegistry providers;
    private final AccessService access;
    private final AnalysisRepository repository;

    public MetadataService(
            ProviderRegistry providers, AccessService access, AnalysisRepository repository) {
        this.providers = providers;
        this.access = access;
        this.repository = repository;
    }

    private MetadataProvider provider(Actor actor) {
        access.requireAdministrator(actor);
        return providers
                .find("gravitino")
                .filter(MetadataProvider.class::isInstance)
                .map(MetadataProvider.class::cast)
                .orElseThrow(DomainException::missing);
    }

    public MetadataProvider.Manifest manifest(Actor actor) {
        return provider(actor).manifest();
    }

    public Outcome execute(Actor actor, String workspace, MetadataProvider.Request input) {
        return execute(actor, workspace, input, provider(actor));
    }

    public Outcome execute(
            Actor actor,
            String workspace,
            MetadataProvider.Request input,
            MetadataProvider provider) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
        var operation =
                provider.manifest().operations().stream()
                        .filter(o -> o.id().equals(input.operationId()))
                        .findFirst()
                        .orElseThrow(DomainException::missing);
        if (!operation.available()) throw DomainException.denied();
        AnalysisRepository.Operation journal =
                operation.readOnly()
                        ? null
                        : repository.beginOperation(workspace, actor, operation.id());
        MetadataProvider.Reply reply;
        try {
            reply = provider.invoke(input);
        } catch (ProviderCallException error) {
            if (journal != null)
                finish(
                        workspace,
                        actor,
                        journal.id(),
                        error.uncertain() ? "UNKNOWN" : "FAILED",
                        error.getMessage());
            throw new DomainException(
                    error.status(),
                    error.uncertain() ? "UPSTREAM_RESULT_UNKNOWN" : "UPSTREAM_REJECTED",
                    error.getMessage());
        } catch (RuntimeException error) {
            if (journal != null) finish(workspace, actor, journal.id(), "UNKNOWN", "上游结果需核对");
            throw new DomainException(503, "UPSTREAM_RESULT_UNKNOWN", "目录操作未完成，请核对上游对象后再处理");
        }
        if (journal != null) {
            try {
                repository.finishOperation(workspace, actor, journal.id(), "SUCCEEDED", "");
            } catch (RuntimeException error) {
                throw new DomainException(503, "UPSTREAM_RESULT_UNKNOWN", "上游已响应，但本地确认未完成，请核对变更记录");
            }
        }
        return new Outcome(journal == null ? "" : journal.id(), operation.id(), reply);
    }

    private void finish(String workspace, Actor actor, String id, String state, String message) {
        try {
            repository.finishOperation(
                    workspace, actor, id, state, Checks.optionalText(message, 255));
        } catch (RuntimeException error) {
            System.getLogger(MetadataService.class.getName())
                    .log(
                            System.Logger.Level.ERROR,
                            "Metadata confirmation requires reconciliation: " + id);
        }
    }

    public PageSlice<AnalysisRepository.Operation> operations(
            Actor actor, String workspace, int page, int size) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.operations(workspace, page, size);
    }

    public record Outcome(String journalId, String operationId, MetadataProvider.Reply response) {}

    public void resolve(Actor actor, String workspace, String id, String state, String message) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
        if (!java.util.Set.of("SUCCEEDED", "FAILED").contains(state == null ? "" : state))
            throw DomainException.invalid("请选择核对后的成功或失败状态");
        String note = Checks.text(message, "核对说明", 200);
        if (note.length() < 3) throw DomainException.invalid("请填写至少三个字符的核对说明");
        repository.resolveOperation(workspace, actor, Checks.id(id), state, note);
    }
}
