package io.catalogx.core.workspace;

public record Workspace(String id, String slug, String name, Role role) {
    public enum Role {
        OWNER,
        EDITOR,
        VIEWER;

        public boolean canWrite() {
            return this == OWNER || this == EDITOR;
        }
    }
}
