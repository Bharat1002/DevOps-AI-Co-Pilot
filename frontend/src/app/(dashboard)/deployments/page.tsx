"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Download, Gauge, RotateCcw, Sparkles, X } from "lucide-react";
import { useWorkspaceContext } from "@/components/AppShell";
import { ConfirmRollbackModal } from "@/components/ConfirmRollbackModal";
import { EvidenceDrawer } from "@/components/EvidenceDrawer";
import { StatusBadge } from "@/components/StatusBadge";
import { ApiClientError, deploymentApi, investigationApi } from "@/lib/api/client";
import type { DeploymentView, InvestigationDetailView } from "@/lib/api/types";

export default function DeploymentsPage() {
  const queryClient = useQueryClient();
  const { activeProject, canApproveRollback } = useWorkspaceContext();
  const [activeRca, setActiveRca] = useState<InvestigationDetailView | null>(null);
  const [riskDeployment, setRiskDeployment] = useState<DeploymentView | null>(null);
  const [rollbackTarget, setRollbackTarget] = useState<DeploymentView | null>(null);
  const [rollbackError, setRollbackError] = useState<string | null>(null);

  const deploymentsQuery = useQuery({
    queryKey: ["deployments", activeProject?.id],
    queryFn: () => deploymentApi.listDeployments(activeProject!.id, 0, 20),
    enabled: Boolean(activeProject?.id),
  });

  const investigationsQuery = useQuery({
    queryKey: ["investigations", activeProject?.id],
    queryFn: () => investigationApi.listByProject(activeProject!.id, 0, 50),
    enabled: Boolean(activeProject?.id),
  });

  const candidatesQuery = useQuery({
    queryKey: ["rollback-candidates", rollbackTarget?.id],
    queryFn: () => deploymentApi.listRollbackCandidates(rollbackTarget!.id),
    enabled: Boolean(rollbackTarget?.id),
  });

  const riskQuery = useQuery({
    queryKey: ["deployment-risk", riskDeployment?.id],
    queryFn: () => deploymentApi.getRisk(riskDeployment!.id),
    enabled: Boolean(riskDeployment?.id),
  });

  const rollbackMutation = useMutation({
    mutationFn: (payload: { targetDeploymentId: string; confirmationToken: string; reason: string }) =>
      deploymentApi.rollback(rollbackTarget!.id, payload),
    onSuccess: () => {
      setRollbackTarget(null);
      setRollbackError(null);
      queryClient.invalidateQueries({ queryKey: ["deployments", activeProject?.id] });
    },
    onError: (err) => {
      setRollbackError(err instanceof ApiClientError ? err.message : "Rollback failed.");
    },
  });

  const investigationsByDeploy = new Map<string, InvestigationDetailView>();
  for (const inv of investigationsQuery.data?.items ?? []) {
    if (inv.deploymentId && !investigationsByDeploy.has(inv.deploymentId)) {
      investigationsByDeploy.set(inv.deploymentId, inv);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-50">Deployments, RCA & Rollbacks</h1>
        <p className="mt-1 text-sm text-slate-400">
          Inspect immutable sha256 digests, evidence-cited root-cause analyses, and approval-gated rollbacks.
        </p>
      </div>

      <section className="overflow-hidden rounded-xl border border-border-subtle bg-surface">
        <table className="w-full text-left text-xs">
          <thead className="border-b border-border-subtle bg-surface-elevated text-slate-400">
            <tr>
              <th className="px-4 py-3">Image & Digest</th>
              <th className="px-4 py-3">Status</th>
              <th className="px-4 py-3">Container</th>
              <th className="px-4 py-3 text-right">Actions</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-border-subtle">
            {(deploymentsQuery.data?.items ?? []).length === 0 ? (
              <tr>
                <td colSpan={4} className="px-4 py-8 text-center text-slate-400">
                  No deployments recorded for this project.
                </td>
              </tr>
            ) : (
              deploymentsQuery.data!.items.map((dep) => {
                const inv = investigationsByDeploy.get(dep.id);
                return (
                  <tr key={dep.id} className="hover:bg-surface-elevated/40">
                    <td className="px-4 py-3">
                      <p className="font-mono text-slate-100">
                        {dep.imageRepository}:{dep.imageTag}
                      </p>
                      <p className="font-mono text-[11px] text-slate-400">{dep.imageDigest}</p>
                    </td>
                    <td className="px-4 py-3">
                      <StatusBadge status={dep.status} />
                    </td>
                    <td className="px-4 py-3 font-mono text-slate-400">
                      {dep.containerId ? dep.containerId.slice(0, 12) : "—"}
                    </td>
                    <td className="px-4 py-3">
                      <div className="flex justify-end gap-2">
                        <button
                          type="button"
                          onClick={() => setRiskDeployment(dep)}
                          className="inline-flex items-center gap-1 rounded border border-border-subtle px-2.5 py-1 text-slate-300 hover:border-warning hover:text-warning"
                        >
                          <Gauge className="h-3 w-3" />
                          Risk
                        </button>
                        <a
                          href={deploymentApi.markdownReportUrl(dep.id)}
                          target="_blank"
                          rel="noreferrer"
                          className="inline-flex items-center gap-1 rounded border border-border-subtle px-2.5 py-1 text-slate-300 hover:border-accent hover:text-accent"
                        >
                          <Download className="h-3 w-3" />
                          Report
                        </a>
                        {inv && (
                          <button
                            type="button"
                            onClick={() => setActiveRca(inv)}
                            className="inline-flex items-center gap-1 rounded border border-accent/40 bg-accent/10 px-2.5 py-1 text-accent hover:bg-accent/20"
                          >
                            <Sparkles className="h-3 w-3" />
                            Inspect RCA
                          </button>
                        )}
                        {canApproveRollback &&
                          ["FAILED", "DEGRADED", "HEALTHY"].includes(dep.status) && (
                            <button
                              type="button"
                              onClick={() => {
                                setRollbackError(null);
                                setRollbackTarget(dep);
                              }}
                              className="inline-flex items-center gap-1 rounded border border-danger/40 bg-danger/10 px-2.5 py-1 text-danger hover:bg-danger/20"
                            >
                              <RotateCcw className="h-3 w-3" />
                              Rollback
                            </button>
                          )}
                      </div>
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </section>

      {riskDeployment && (
        <section className="rounded-xl border border-border-subtle bg-surface p-5">
          <div className="flex items-start justify-between gap-4">
            <div>
              <p className="text-[11px] font-medium uppercase tracking-wider text-warning">
                Stage A Predictive Risk Assessment
              </p>
              <h2 className="mt-0.5 font-mono text-sm font-semibold text-slate-100">
                {riskDeployment.imageRepository}:{riskDeployment.imageTag}
              </h2>
            </div>
            <button
              type="button"
              onClick={() => setRiskDeployment(null)}
              className="rounded p-1 text-slate-400 hover:bg-surface-elevated hover:text-slate-100"
              aria-label="Close risk assessment"
            >
              <X className="h-4 w-4" />
            </button>
          </div>

          {riskQuery.isLoading ? (
            <p className="mt-3 text-xs text-slate-400">Calculating Stage A risk score...</p>
          ) : riskQuery.isError ? (
            <p className="mt-3 text-xs text-danger">Failed to load risk score for this deployment.</p>
          ) : riskQuery.data ? (
            <div className="mt-4 space-y-4">
              <div className="flex flex-wrap items-center gap-3">
                <span className="rounded-lg border border-border-subtle bg-surface-elevated px-3 py-1.5 font-mono text-lg font-semibold text-slate-100">
                  {riskQuery.data.risk_score}/100
                </span>
                <StatusBadge status={riskQuery.data.risk_level} />
                <span className="text-xs text-slate-400">{riskQuery.data.stage}</span>
              </div>
              <p className="text-xs text-slate-200">{riskQuery.data.recommendation}</p>
              <div className="space-y-2">
                {riskQuery.data.factors.map((f) => (
                  <div
                    key={f.name}
                    className="flex items-start justify-between gap-3 rounded-lg border border-border-subtle bg-surface-elevated/60 px-3 py-2 text-xs"
                  >
                    <div>
                      <p className="font-medium text-slate-100">{f.name}</p>
                      <p className="text-slate-400">{f.explanation}</p>
                    </div>
                    <span className="shrink-0 font-mono text-warning">+{f.points}</span>
                  </div>
                ))}
              </div>
            </div>
          ) : null}
        </section>
      )}

      <EvidenceDrawer investigation={activeRca} onClose={() => setActiveRca(null)} />

      <ConfirmRollbackModal
        currentDeployment={rollbackTarget}
        candidates={candidatesQuery.data ?? []}
        submitting={rollbackMutation.isPending}
        error={rollbackError}
        onConfirm={(payload) => rollbackMutation.mutate(payload)}
        onCancel={() => setRollbackTarget(null)}
      />
    </div>
  );
}
