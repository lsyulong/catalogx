package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.audit.AuditEvent;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.core.workspace.WorkspaceService;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Delete;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.annotation.Put;
import org.noear.solon.core.handle.Context;

import java.util.List;
import java.util.Map;

@Controller
@Mapping("/api/v1")
@SaCheckLogin
public class WorkspaceController {
    @Inject private WorkspaceService workspaces;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("/workspaces/ownership")
    public io.catalogx.core.CatalogRepository.Ownership ownership() {
        return workspaces.ownership(request.actor(), request.workspace());
    }

    @org.noear.solon.annotation.Put
    @Mapping("/workspaces/ownership")
    public io.catalogx.core.CatalogRepository.Ownership transfer(Context context) {
        var input = RequestBody.read(context, TransferInput.class);
        return workspaces.transfer(
                request.actor(), request.workspace(), input.targetUserId(), input.version());
    }

    public record TransferInput(String targetUserId, Long version) {}

    @Get
    @Mapping("/workspaces")
    public List<Workspace> list() {
        return workspaces.list(request.actor());
    }

    @Post
    @Mapping("/workspaces")
    public Workspace create(Context context) {
        WorkspaceInput input = RequestBody.read(context, WorkspaceInput.class);
        context.status(201);
        return workspaces.create(request.actor(), input.slug(), input.name());
    }

    @Get
    @Mapping("/members")
    public List<CatalogRepository.Member> members() {
        return workspaces.members(request.actor(), request.workspace());
    }

    @Put
    @Mapping("/members/{userId}")
    public Object member(Context context, String userId) {
        MemberInput input = RequestBody.read(context, MemberInput.class);
        workspaces.setMember(request.actor(), request.workspace(), userId, input.role());
        return Map.of("saved", true);
    }

    @Delete
    @Mapping("/members/{userId}")
    public Object remove(String userId) {
        workspaces.removeMember(request.actor(), request.workspace(), userId);
        return Map.of("removed", true);
    }

    @Get
    @Mapping("/audit")
    public PageSlice<AuditEvent> audit(Integer page, Integer size) {
        return workspaces.audit(
                request.actor(),
                request.workspace(),
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    public record WorkspaceInput(String slug, String name) {}

    public record MemberInput(Workspace.Role role) {}
}
