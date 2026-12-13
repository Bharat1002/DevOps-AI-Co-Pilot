package com.copilot.pipeline;

public enum PipelineExecutionStatus {
    RECEIVED,
    TRIGGERING,
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    UNSTABLE,
    ABORTED,
    TIMED_OUT;

    public boolean isTerminal() {
        return switch (this) {
            case SUCCEEDED, FAILED, UNSTABLE, ABORTED, TIMED_OUT -> true;
            default -> false;
        };
    }

    public boolean canTransitionTo(PipelineExecutionStatus next) {
        if (this.isTerminal()) {
            // Terminal-state immutability invariant (Section 5.1)
            return false;
        }
        if (this == next) {
            return true;
        }
        return switch (this) {
            case RECEIVED -> next == TRIGGERING || next == FAILED || next == ABORTED;
            case TRIGGERING -> next == QUEUED || next == RUNNING || next == FAILED || next == ABORTED;
            case QUEUED -> next == RUNNING || next == ABORTED || next == SUCCEEDED || next == FAILED || next == UNSTABLE || next == TIMED_OUT;
            case RUNNING -> next == SUCCEEDED || next == FAILED || next == UNSTABLE || next == ABORTED || next == TIMED_OUT;
            default -> false;
        };
    }
}
