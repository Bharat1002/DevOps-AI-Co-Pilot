from app.schemas.rca import RCAPayload


class CitationValidationError(ValueError):
    """Raised when an LLM cites fabricated or missing evidence_ids."""


def validate_citations(rca: RCAPayload, valid_evidence_ids: set[str]) -> None:
    if not rca.probable_causes:
        raise CitationValidationError("probable_causes must contain at least one cause.")

    for idx, cause in enumerate(rca.probable_causes):
        if not cause.evidence_ids:
            raise CitationValidationError(f"probable_causes[{idx}] has no evidence_ids.")
        invalid = [eid for eid in cause.evidence_ids if eid not in valid_evidence_ids]
        if invalid:
            raise CitationValidationError(
                f"probable_causes[{idx}] cites unknown evidence_ids {invalid}; "
                f"allowed IDs are {sorted(valid_evidence_ids)}."
            )
