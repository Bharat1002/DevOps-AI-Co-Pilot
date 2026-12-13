package com.copilot.pipeline;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pipeline_executions")
public class PipelineExecutionEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private UUID workspaceId;

    @Column(name = "repository_id", nullable = false, updatable = false)
    private UUID repositoryId;

    @Nullable
    @Column(name = "mapping_id")
    private UUID mappingId;

    @Column(name = "trigger_source", nullable = false, length = 32)
    private String triggerSource;

    @Nullable
    @Column(name = "triggered_by_user_id")
    private UUID triggeredByUserId;

    @Column(name = "commit_sha", nullable = false, length = 64)
    private String commitSha;

    @Nullable
    @Column(name = "commit_message")
    private String commitMessage;

    @Column(name = "branch", nullable = false, length = 255)
    private String branch;

    @Nullable
    @Column(name = "jenkins_queue_id")
    private Long jenkinsQueueId;

    @Nullable
    @Column(name = "jenkins_build_number")
    private Integer jenkinsBuildNumber;

    @Nullable
    @Column(name = "jenkins_build_url", length = 512)
    private String jenkinsBuildUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private PipelineExecutionStatus status;

    @Nullable
    @Column(name = "log_artifact_path", length = 512)
    private String logArtifactPath;

    @Nullable
    @Column(name = "log_byte_size")
    private Long logByteSize;

    @Nullable
    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Version
    @Column(name = "version", nullable = false)
    private long version = 0L;

    @Nullable
    @Column(name = "started_at")
    private Instant startedAt;

    @Nullable
    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PipelineExecutionEntity() {}

    public PipelineExecutionEntity(
            UUID workspaceId,
            UUID repositoryId,
            @Nullable UUID mappingId,
            String triggerSource,
            @Nullable UUID triggeredByUserId,
            String commitSha,
            @Nullable String commitMessage,
            String branch,
            @Nullable String correlationId
    ) {
        this.id = UuidV7.generate();
        this.workspaceId = workspaceId;
        this.repositoryId = repositoryId;
        this.mappingId = mappingId;
        this.triggerSource = triggerSource;
        this.triggeredByUserId = triggeredByUserId;
        this.commitSha = commitSha;
        this.commitMessage = commitMessage;
        this.branch = branch;
        this.status = PipelineExecutionStatus.RECEIVED;
        this.correlationId = correlationId;
        this.createdAt = Instant.now();
    }

    public boolean transitionTo(PipelineExecutionStatus target, Instant when) {
        if (!this.status.canTransitionTo(target)) {
            return false;
        }
        this.status = target;
        if (target == PipelineExecutionStatus.RUNNING && this.startedAt == null) {
            this.startedAt = when;
        }
        if (target.isTerminal() && this.finishedAt == null) {
            this.finishedAt = when;
        }
        return true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public UUID getRepositoryId() {
        return repositoryId;
    }

    public @Nullable UUID getMappingId() {
        return mappingId;
    }

    public String getTriggerSource() {
        return triggerSource;
    }

    public @Nullable UUID getTriggeredByUserId() {
        return triggeredByUserId;
    }

    public String getCommitSha() {
        return commitSha;
    }

    public @Nullable String getCommitMessage() {
        return commitMessage;
    }

    public String getBranch() {
        return branch;
    }

    public @Nullable Long getJenkinsQueueId() {
        return jenkinsQueueId;
    }

    public void setJenkinsQueueId(@Nullable Long jenkinsQueueId) {
        this.jenkinsQueueId = jenkinsQueueId;
    }

    public @Nullable Integer getJenkinsBuildNumber() {
        return jenkinsBuildNumber;
    }

    public void setJenkinsBuildNumber(@Nullable Integer jenkinsBuildNumber) {
        this.jenkinsBuildNumber = jenkinsBuildNumber;
    }

    public @Nullable String getJenkinsBuildUrl() {
        return jenkinsBuildUrl;
    }

    public void setJenkinsBuildUrl(@Nullable String jenkinsBuildUrl) {
        this.jenkinsBuildUrl = jenkinsBuildUrl;
    }

    public PipelineExecutionStatus getStatus() {
        return status;
    }

    public @Nullable String getLogArtifactPath() {
        return logArtifactPath;
    }

    public void setLogArtifactPath(@Nullable String logArtifactPath) {
        this.logArtifactPath = logArtifactPath;
    }

    public @Nullable Long getLogByteSize() {
        return logByteSize;
    }

    public void setLogByteSize(@Nullable Long logByteSize) {
        this.logByteSize = logByteSize;
    }

    public @Nullable String getCorrelationId() {
        return correlationId;
    }

    public long getVersion() {
        return version;
    }

    public @Nullable Instant getStartedAt() {
        return startedAt;
    }

    public @Nullable Instant getFinishedAt() {
        return finishedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
