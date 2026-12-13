"use client";

import { useState } from "react";
import { RotateCcw, ShieldAlert, X } from "lucide-react";
import type { DeploymentView } from "@/lib/api/types";

interface ConfirmRollbackModalProps {
  currentDeployment: DeploymentView | null;
  candidates: DeploymentView[];
  submitting: boolean;
  error: string | null;
  onConfirm: (payload: {
    targetDeploymentId: string;
    confirmationToken: string;
    reason: string;
  }) => void;
  onCancel: () => void;
}

export function ConfirmRollbackModal({
  currentDeployment,
  candidates,
  submitting,
  error,
  onConfirm,
  onCancel,
}: ConfirmRollbackModalProps) {
  const [selectedTargetId, setSelectedTargetId] = useState<string>(candidates[0]?.id ?? "");
  const [confirmationInput, setConfirmationInput] = useState("");
  const [reason, setReason] = useState("");

  if (!currentDeployment) {
    return null;
  }

  const target = candidates.find((c) => c.id === selectedTargetId) ?? candidates[0] ?? null;
  const requiredPhrase = target ? `ROLLBACK:${target.imageDigest.slice(0, 19)}` : "ROLLBACK";
  const canSubmit =
    Boolean(target) &&
    confirmationInput.trim() === requiredPhrase &&
    reason.trim().length >= 5 &&
    !submitting;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-xs">
      <div className="w-full max-w-lg rounded-2xl border border-border-subtle bg-surface p-6 shadow-2xl">
        <div className="mb-4 flex items-center justify-between">
          <div className="flex items-center gap-2 text-danger">
            <ShieldAlert className="h-5 w-5" />
            <h2 className="text-lg font-semibold text-slate-100">Approve Deployment Rollback</h2>
          </div>
          <button
            type="button"
            onClick={onCancel}
            aria-label="Cancel rollback"
            className="rounded-lg p-1 text-slate-400 hover:bg-surface-elevated hover:text-slate-100"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="mb-4 space-y-2 rounded-xl border border-border-subtle bg-canvas p-3 text-xs">
          <p className="text-slate-400">
            Current Digest: <span className="font-mono text-danger">{currentDeployment.imageDigest}</span>
          </p>
          {target ? (
            <p className="text-slate-400">
              Restore Digest: <span className="font-mono text-healthy">{target.imageDigest}</span> ({target.imageTag})
            </p>
          ) : (
            <p className="text-warning">No verified prior healthy deployments available in this environment.</p>
          )}
        </div>

        <div className="space-y-4">
          {candidates.length > 0 && (
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">
                Target Verified Healthy Release
              </label>
              <select
                value={target?.id ?? ""}
                onChange={(e) => setSelectedTargetId(e.target.value)}
                className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 font-mono text-xs text-slate-100"
              >
                {candidates.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.imageTag} · {c.imageDigest.slice(0, 24)}
                  </option>
                ))}
              </select>
            </div>
          )}

          <div>
            <label className="mb-1 block text-xs font-medium text-slate-300">
              Rollback Reason (recorded in immutable audit log)
            </label>
            <input
              type="text"
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="e.g., Restore healthy release after APP_DB_URL failure"
              className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 text-sm text-slate-100"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs font-medium text-slate-300">
              Type <span className="font-mono text-accent">{requiredPhrase}</span> to confirm
            </label>
            <input
              type="text"
              value={confirmationInput}
              onChange={(e) => setConfirmationInput(e.target.value)}
              placeholder={requiredPhrase}
              className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 font-mono text-sm text-slate-100"
            />
          </div>

          {error && <p className="text-xs text-danger">{error}</p>}

          <div className="flex justify-end gap-3 pt-2">
            <button
              type="button"
              onClick={onCancel}
              className="rounded-lg border border-border-subtle px-4 py-2 text-sm text-slate-300 hover:bg-surface-elevated"
            >
              Cancel
            </button>
            <button
              type="button"
              disabled={!canSubmit}
              onClick={() =>
                target &&
                onConfirm({
                  targetDeploymentId: target.id,
                  confirmationToken: confirmationInput.trim(),
                  reason: reason.trim(),
                })
              }
              className="inline-flex items-center gap-2 rounded-lg bg-danger px-4 py-2 text-sm font-medium text-white transition hover:bg-red-600 disabled:cursor-not-allowed disabled:opacity-40"
            >
              <RotateCcw className="h-4 w-4" />
              {submitting ? "Rolling back..." : "Execute Rollback"}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
