from xml.sax.saxutils import escape

from app.schemas.rca import EvidenceItemInput


def wrap_untrusted_evidence(items: list[EvidenceItemInput]) -> str:
    """Isolates all untrusted log/commit text inside explicit XML boundaries.

    Escapes XML meta-characters so adversarial log text containing closing
    </untrusted_evidence> tags cannot escape the data envelope.
    """
    blocks: list[str] = []
    for item in items:
        safe_id = escape(item.evidence_id, {'"': "&quot;"})
        safe_type = escape(item.source_type, {'"': "&quot;"})
        safe_ref = escape(item.source_ref, {'"': "&quot;"})
        safe_body = escape(item.excerpt)
        blocks.append(
            f'<untrusted_evidence id="{safe_id}" source_type="{safe_type}" source_ref="{safe_ref}">\n'
            f"{safe_body}\n"
            "</untrusted_evidence>"
        )
    return "\n\n".join(blocks)
