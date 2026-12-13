package com.copilot.deployment;

public enum DeploymentStatus {
    PENDING,
    DEPLOYING,
    VERIFYING,
    HEALTHY,
    DEGRADED,
    FAILED,
    SUPERSEDED,
    ROLLED_BACK;

    public boolean canTransitionTo(DeploymentStatus next) {
        if (this == next) {
            return true;
        }
        return switch (this) {
            case PENDING -> next == DEPLOYING || next == FAILED;
            case DEPLOYING -> next == VERIFYING || next == FAILED;
            case VERIFYING -> next == HEALTHY || next == FAILED;
            case HEALTHY -> next == DEGRADED || next == SUPERSEDED || next == ROLLED_BACK;
            case DEGRADED -> next == HEALTHY || next == SUPERSEDED || next == ROLLED_BACK;
            case FAILED -> next == ROLLED_BACK;
            case SUPERSEDED, ROLLED_BACK -> false;
        };
    }
}
