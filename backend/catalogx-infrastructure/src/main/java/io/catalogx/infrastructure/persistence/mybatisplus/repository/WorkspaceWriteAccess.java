package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import io.catalogx.core.DomainException;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.MembershipEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.UserEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.MembershipMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.UserMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.WorkspaceMapper;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.Component;

@Component
public class WorkspaceWriteAccess {
    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Db("catalogx")
    private UserMapper users;

    @Db("catalogx")
    private MembershipMapper members;

    public void requireMember(String workspace, Actor actor) {
        lockMembership(workspace, actor, false);
    }

    public void requireOwner(String workspace, Actor actor) {
        owner(lockMembership(workspace, actor, false));
    }

    public void requireAdministratorOwner(String workspace, Actor actor) {
        owner(lockMembership(workspace, actor, true));
    }

    // Called inside the write transaction. Ownership transfer takes the workspace lock first too.
    private MembershipEntity lockMembership(String workspace, Actor actor, boolean administrator) {
        workspaces.lockWrites(workspace);
        var user =
                users.selectOne(
                        Wrappers.<UserEntity>lambdaQuery()
                                .eq(UserEntity::getId, actor.id())
                                .last("FOR SHARE"));
        if (user == null
                || !user.getEnabled()
                || user.getMustChangePassword()
                || (administrator && !user.getAdministrator())) throw DomainException.denied();
        var member =
                members.selectOne(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getWorkspaceId, workspace)
                                .eq(MembershipEntity::getUserId, actor.id())
                                .last("FOR SHARE"));
        if (member == null) throw DomainException.denied();
        return member;
    }

    private static void owner(MembershipEntity membership) {
        if (!"OWNER".equals(membership.getRole())) throw DomainException.denied();
    }
}
