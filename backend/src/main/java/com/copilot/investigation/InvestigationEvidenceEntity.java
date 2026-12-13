package com.copilot.investigation;

import com.copilot.common.util.UuidV7;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "investigation_evidence")
public class InvestigationEvidenceEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "evidence_code", nullable = false, length = 64)
    private String evidenceCode;

    @Column(name = "investigation_id", nullable = false, updatable = false)
    private UUID investigationId;

    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType;

    @Column(name = "source_ref", nullable = false, length = 255)
    private String sourceRef;

    @Column(name = "redacted_excerpt", nullable = false)
    private String redactedExcerpt;

    @Column(name = "observed_at", nullable = false, updatable = false)
    private Instant observedAt;

    protected InvestigationEvidenceEntity() {}

    public InvestigationEvidenceEntity(
            UUID investigationId,
            String evidenceCode,
            String sourceType,
            String sourceRef,
            String redactedExcerpt
    ) {
        this.id = UuidV7.generate();
        this.investigationId = investigationId;
        this.evidenceCode = evidenceCode;
        this.sourceType = sourceType;
        this.sourceRef = sourceRef;
        this.redactedExcerpt = redactedExcerpt;
        this.observedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getEvidenceCode() {
        return evidenceCode;
    }

    public UUID getInvestigationId() {
        return investigationId;
    }

    public String getSourceType() {
        return sourceType;
    }

    public String getSourceRef() {
        return sourceRef;
    }

    public String getRedactedExcerpt() {
        return redactedExcerpt;
    }

    public Instant getObservedAt() {
        return observedAt;
    }
}
