package com.copilot.workspace;

public enum WorkspaceRole {
    VIEWER(1),
    DEVELOPER(2),
    DEVOPS_ENGINEER(3),
    ADMIN(4);

    private final int rank;

    WorkspaceRole(int rank) {
        this.rank = rank;
    }

    public boolean satisfies(WorkspaceRole minimumRequired) {
        return this.rank >= minimumRequired.rank;
    }
}
