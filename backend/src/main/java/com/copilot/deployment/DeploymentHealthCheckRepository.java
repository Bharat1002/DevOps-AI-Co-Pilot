package com.copilot.deployment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DeploymentHealthCheckRepository extends JpaRepository<DeploymentHealthCheckEntity, UUID> {

    List<DeploymentHealthCheckEntity> findByDeploymentIdOrderByCheckedAtDesc(UUID deploymentId);
}
