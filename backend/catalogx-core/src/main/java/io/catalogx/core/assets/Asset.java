package io.catalogx.core.assets;

import java.time.OffsetDateTime;

/** Registered metadata only. Registration does not confer query access. */
public record Asset(
        String id,
        String workspaceId,
        String name,
        String qualifiedName,
        String kind,
        String description,
        String source,
        long version,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {}
