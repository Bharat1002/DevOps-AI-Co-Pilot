package com.copilot.deployment;

import java.util.Map;
import java.util.UUID;

/**
 * Runtime deployment abstraction (ADR-005).
 * v1 ships DockerProxyDeploymentAdapter; Kubernetes adapter plugs in without changing domain logic.
 */
public interface DeploymentAdapter {

    String LABEL_MANAGED = "copilot.managed";
    String LABEL_WORKSPACE_ID = "copilot.workspace_id";
    String LABEL_PROJECT_ID = "copilot.project_id";
    String LABEL_ENV = "copilot.env";

    record DeploySpec(
            UUID workspaceId,
            UUID projectId,
            String projectSlug,
            String environmentName,
            String imageReference,
            String containerName,
            int containerPort,
            int hostPort,
            String healthPath,
            Map<String, String> envVars
    ) {}

    record DeployResult(
            String containerId,
            String containerName,
            String probeUrl
    ) {}

    record ContainerInspection(
            String containerId,
            String status,
            boolean running,
            int restartCount,
            boolean managedByCopilot,
            Map<String, String> labels
    ) {}

    DeployResult deploy(DeploySpec spec);

    ContainerInspection inspectContainer(String containerIdOrName);

    void stopAndRemove(String containerIdOrName);

    String fetchContainerLogs(String containerIdOrName, int tailLines);
}
