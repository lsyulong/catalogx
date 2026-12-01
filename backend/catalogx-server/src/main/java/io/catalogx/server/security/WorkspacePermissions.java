package io.catalogx.server.security;

import cn.dev33.satoken.stp.StpInterface;

import io.catalogx.core.access.AccessService;

import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.handle.Context;

import java.util.List;

@Component
public class WorkspacePermissions implements StpInterface {
    @Inject private AccessService access;
    @Inject private CurrentRequest request;

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        if (!request.actor().id().equals(loginId.toString())) return List.of();
        return access.permissions(loginId.toString(), Context.current().header("X-Workspace-Id"));
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        return List.of();
    }
}
