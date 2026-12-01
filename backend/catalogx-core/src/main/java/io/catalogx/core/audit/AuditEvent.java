package io.catalogx.core.audit;

import java.time.OffsetDateTime;

public record AuditEvent(
        String id,
        String workspaceId,
        String actorId,
        String actorName,
        String action,
        String targetId,
        String summary,
        OffsetDateTime occurredAt) {}
