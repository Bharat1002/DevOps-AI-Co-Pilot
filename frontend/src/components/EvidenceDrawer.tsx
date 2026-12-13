"use client";

import { useState } from "react";
import { AlertTriangle, FileText, ShieldAlert, X } from "lucide-react";
import type { InvestigationDetailView } from "@/lib/api/types";
import { StatusBadge } from "./StatusBadge";

interface EvidenceDrawerProps {
  investigation: InvestigationDetailView | null;
  onClose: () => void;
}

/**
 * Displays structured AI Root-Cause Analysis with explicit "AI Heuristic Assessment"
 * framing, clickable evidence_id chips opening redacted excerpts, and limitations.
 * Renders all LLM strings as plain React text nodes (never dangerouslySetInnerHTML).
 */
export function EvidenceDrawer({ investigation, onClose }: EvidenceDrawerProps) {
  const [selectedEvidenceCode, setSelectedEvidenceCode] = useState<string | null>(null);

  if (!investigation) {
    return null;
  }

  const analysis = investigation.latestAnalysis;
  const rca = analysis?.structuredRca;
  const activeEvidence =
    investigation.evidence.find((e) => e.evidenceCode === selectedEvidenceCode) ??
    investigation.evidence[0] ??
    null;

  return (
    <div className="fixed inset-0 z-50 flex justify-end bg-black/60 backdrop-blur-xs">
      <aside className="flex h-full w-full max-w-2xl flex-col border-l border-border-subtle bg-canvas shadow-2xl">
        <header className="flex items-center justify-between border-b border-border-subtle bg-surface px-6 py-4">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <span className="rounded bg-accent/15 px-2 py-0.5 text-xs font-semibold text-accent">
                AI Heuristic Assessment
              </span>
              <StatusBadge status={investigation.status} />
              {analysis && (
                <span className="rounded border border-border-subtle px-2 py-0.5 font-mono text-xs text-slate-300">
                  {analysis.analysisMode}
                </span>
              )}
            </div>
            <h2 className="text-lg font-semibold text-slate-100">
              {investigation.failureCategory ?? "Investigation"}
            </h2>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close RCA drawer"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-surface-elevated hover:text-slate-100"
          >
            <X className="h-5 w-5" />
          </button>
        </header>

        <div className="flex-1 space-y-6 overflow-y-auto p-6">
          {investigation.rollbackRecommended && (
            <div className="flex items-start gap-3 rounded-xl border border-danger/40 bg-danger/10 p-4 text-sm text-red-200">
              <ShieldAlert className="mt-0.5 h-5 w-5 shrink-0 text-danger" />
              <div>
                <p className="font-semibold text-red-100">Rollback Recommended</p>
                <p className="mt-1 text-xs text-red-200/90">
                  Review cited evidence below before approving a rollback to a verified prior sha256 digest.
                </p>
              </div>
            </div>
          )}

          {investigation.similarIncidents14d > 1 && (
            <p className="rounded-lg border border-warning/30 bg-warning/10 px-3 py-2 text-xs text-warning">
              Seen {investigation.similarIncidents14d} times in the last 14 days (matching error fingerprint).
            </p>
          )}

          {rca ? (
            <>
              <section className="space-y-2">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400">Summary</h3>
                <p className="rounded-lg border border-border-subtle bg-surface p-4 text-sm leading-relaxed text-slate-200">
                  {rca.summary}
                </p>
              </section>

              <section className="space-y-3">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
                  Probable Causes & Grounded Citations
                </h3>
                {rca.probable_causes.map((cause, idx) => (
                  <div
                    key={idx}
                    className="space-y-2 rounded-xl border border-border-subtle bg-surface p-4"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <h4 className="text-sm font-semibold text-slate-100">{cause.title}</h4>
                      <span className="font-mono text-xs text-accent">
                        {Math.round(cause.confidence * 100)}% confidence
                      </span>
                    </div>
                    <p className="text-sm text-slate-300">{cause.explanation}</p>
                    <div className="flex flex-wrap gap-2 pt-1">
                      {cause.evidence_ids.map((code) => (
                        <button
                          key={code}
                          type="button"
                          onClick={() => setSelectedEvidenceCode(code)}
                          className={`inline-flex items-center gap-1 rounded-md border px-2 py-1 font-mono text-xs transition ${
                            activeEvidence?.evidenceCode === code
                              ? "border-accent bg-accent/20 text-accent"
                              : "border-border-subtle bg-surface-elevated text-slate-300 hover:border-accent/60"
                          }`}
                        >
                          <FileText className="h-3 w-3" />
                          {code}
                        </button>
                      ))}
                    </div>
                  </div>
                ))}
              </section>

              <section className="space-y-3">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
                  Suggested Fixes
                </h3>
                {rca.suggested_fixes.map((fix, idx) => (
                  <div
                    key={idx}
                    className="space-y-2 rounded-xl border border-border-subtle bg-surface p-4"
                  >
                    <h4 className="text-sm font-semibold text-slate-100">{fix.title}</h4>
                    <ol className="list-decimal space-y-1 pl-5 text-sm text-slate-300">
                      {fix.steps.map((step, sIdx) => (
                        <li key={sIdx}>{step}</li>
                      ))}
                    </ol>
                    {fix.patch_hint && (
                      <pre className="mt-2 overflow-x-auto rounded-lg bg-[#070b16] p-3 font-mono text-xs text-accent">
                        {fix.patch_hint}
                      </pre>
                    )}
                  </div>
                ))}
              </section>

              {rca.limitations.length > 0 && (
                <section className="space-y-2">
                  <h3 className="flex items-center gap-1.5 text-xs font-semibold uppercase tracking-wider text-slate-400">
                    <AlertTriangle className="h-3.5 w-3.5 text-warning" />
                    Limitations
                  </h3>
                  <ul className="list-disc space-y-1 rounded-lg border border-border-subtle bg-surface p-4 pl-8 text-xs text-slate-400">
                    {rca.limitations.map((lim, idx) => (
                      <li key={idx}>{lim}</li>
                    ))}
                  </ul>
                </section>
              )}
            </>
          ) : (
            <p className="text-sm text-slate-400">Analysis is pending or in progress.</p>
          )}

          {activeEvidence && (
            <section className="space-y-2">
              <div className="flex items-center justify-between">
                <h3 className="text-xs font-semibold uppercase tracking-wider text-slate-400">
                  Redacted Evidence Excerpt ({activeEvidence.evidenceCode})
                </h3>
                <span className="font-mono text-xs text-slate-500">
                  {activeEvidence.sourceType} · {activeEvidence.sourceRef}
                </span>
              </div>
              <pre className="max-h-64 overflow-auto rounded-xl border border-border-subtle bg-[#070b16] p-4 font-mono text-xs leading-relaxed text-slate-200">
                {activeEvidence.redactedExcerpt}
              </pre>
            </section>
          )}
        </div>
      </aside>
    </div>
  );
}
