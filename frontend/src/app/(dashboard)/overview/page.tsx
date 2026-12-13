"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { Activity, AlertTriangle, Clock, Gauge, Sparkles } from "lucide-react";
import { useWorkspaceContext } from "@/components/AppShell";
import { EvidenceDrawer } from "@/components/EvidenceDrawer";
import { StatusBadge } from "@/components/StatusBadge";
import { investigationApi, metricsApi, pipelineApi } from "@/lib/api/client";
import type { InvestigationDetailView } from "@/lib/api/types";

export default function OverviewPage() {
  const { activeProject } = useWorkspaceContext();
  const [selectedInvestigation, setSelectedInvestigation] = useState<InvestigationDetailView | null>(null);

  const doraQuery = useQuery({
    queryKey: ["dora", activeProject?.id],
    queryFn: () => metricsApi.dora(activeProject!.id, 30),
    enabled: Boolean(activeProject?.id),
  });

  const executionsQuery = useQuery({
    queryKey: ["executions", activeProject?.id],
    queryFn: () => pipelineApi.listExecutions(activeProject!.id, 0, 8),
    enabled: Boolean(activeProject?.id),
  });

  const investigationsQuery = useQuery({
    queryKey: ["investigations", activeProject?.id],
    queryFn: () => investigationApi.listByProject(activeProject!.id, 0, 8),
    enabled: Boolean(activeProject?.id),
  });

  const dora = doraQuery.data;

  return (
    <div className="space-y-8">
      <div>
        <h1 className="text-2xl font-semibold text-slate-50">Delivery Overview & DORA Metrics</h1>
        <p className="mt-1 text-sm text-slate-400">
          {activeProject
            ? `30-day delivery health for project ${activeProject.name}`
            : "Create or select a workspace and project to view delivery telemetry."}
        </p>
      </div>

      <section className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <MetricCard
          label="Deployment Frequency"
          value={dora ? `${dora.deploymentFrequencyPerDay}/day` : "—"}
          sub={dora ? `${dora.totalDeployments} deploys in 30d` : "Awaiting data"}
          icon={Activity}
        />
        <MetricCard
          label="Change Failure Rate"
          value={dora ? `${dora.changeFailureRatePercent}%` : "—"}
          sub={dora ? `${dora.failedOrDegradedDeployments} failed or rolled back` : "Awaiting data"}
          icon={AlertTriangle}
        />
        <MetricCard
          label="Lead Time for Changes"
          value={dora ? `${Math.round(dora.meanLeadTimeSeconds)}s` : "—"}
          sub="Commit / trigger to healthy deploy"
          icon={Clock}
        />
        <MetricCard
          label="Mean Time to Recovery"
          value={dora ? `${Math.round(dora.meanTimeToRecoverySeconds)}s` : "—"}
          sub="Failure to restored healthy digest"
          icon={Gauge}
        />
      </section>

      <div className="grid gap-6 lg:grid-cols-2">
        <section className="rounded-xl border border-border-subtle bg-surface p-5">
          <h2 className="mb-4 text-sm font-semibold text-slate-100">Recent Pipeline Runs</h2>
          <div className="space-y-2.5">
            {(executionsQuery.data?.items ?? []).length === 0 ? (
              <p className="text-xs text-slate-400">No pipeline executions recorded yet.</p>
            ) : (
              executionsQuery.data!.items.map((exec) => (
                <div
                  key={exec.id}
                  className="flex items-center justify-between rounded-lg border border-border-subtle bg-canvas px-3.5 py-2.5 text-xs"
                >
                  <div className="min-w-0">
                    <p className="truncate font-mono text-slate-100">
                      {exec.branch} · {exec.commitSha.slice(0, 8)}
                    </p>
                    <p className="truncate text-slate-400">{exec.commitMessage ?? exec.triggerSource}</p>
                  </div>
                  <StatusBadge status={exec.status} />
                </div>
              ))
            )}
          </div>
        </section>

        <section className="rounded-xl border border-border-subtle bg-surface p-5">
          <h2 className="mb-4 flex items-center gap-2 text-sm font-semibold text-slate-100">
            <Sparkles className="h-4 w-4 text-accent" />
            Recent AI Investigations
          </h2>
          <div className="space-y-2.5">
            {(investigationsQuery.data?.items ?? []).length === 0 ? (
              <p className="text-xs text-slate-400">No failure investigations yet.</p>
            ) : (
              investigationsQuery.data!.items.map((inv) => (
                <button
                  key={inv.id}
                  type="button"
                  onClick={() => setSelectedInvestigation(inv)}
                  className="flex w-full items-center justify-between rounded-lg border border-border-subtle bg-canvas px-3.5 py-2.5 text-left text-xs transition hover:border-accent/60"
                >
                  <div className="min-w-0">
                    <p className="truncate font-semibold text-slate-100">
                      {inv.failureCategory ?? "Analyzing..."}
                    </p>
                    <p className="truncate text-slate-400">
                      {inv.latestAnalysis?.structuredRca.summary ?? "Evidence bundled"}
                    </p>
                  </div>
                  <StatusBadge status={inv.status} />
                </button>
              ))
            )}
          </div>
        </section>
      </div>

      <EvidenceDrawer
        investigation={selectedInvestigation}
        onClose={() => setSelectedInvestigation(null)}
      />
    </div>
  );
}

function MetricCard({
  label,
  value,
  sub,
  icon: Icon,
}: {
  label: string;
  value: string;
  sub: string;
  icon: typeof Activity;
}) {
  return (
    <div className="rounded-xl border border-border-subtle bg-surface p-5">
      <div className="mb-3 flex items-center justify-between text-slate-400">
        <span className="text-xs font-medium">{label}</span>
        <Icon className="h-4 w-4 text-accent" />
      </div>
      <p className="font-mono text-2xl font-semibold text-slate-50">{value}</p>
      <p className="mt-1 text-xs text-slate-400">{sub}</p>
    </div>
  );
}
