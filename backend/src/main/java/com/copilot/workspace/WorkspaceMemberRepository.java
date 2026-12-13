package com.copilot.workspace;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkspaceMemberRepository extends JpaRepository<WorkspaceMemberEntity, WorkspaceMemberId> {

    Optional<WorkspaceMemberEntity> findByIdWorkspaceIdAndIdUserId(UUID workspaceId, UUID userId);

    List<WorkspaceMemberEntity> findByIdUserId(UUID userId);

    List<WorkspaceMemberEntity> findByIdWorkspaceIdOrderByCreatedAtAsc(UUID workspaceId);
}
