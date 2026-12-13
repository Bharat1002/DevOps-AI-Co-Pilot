"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Play, RefreshCw } from "lucide-react";
import { useWorkspaceContext } from "@/components/AppShell";
import { LogTerminal } from "@/components/LogTerminal";
import { StatusBadge } from "@/components/StatusBadge";
import { pipelineApi } from "@/lib/api/client";

export default function PipelinesPage() {
  const queryClient = useQueryClient();
  const { activeProject, canTriggerPipeline } = useWorkspaceContext();
  const [selectedExecutionId, setSelectedExecutionId] = useState<string | null>(null);
  const [branch, setBranch] = useState("main");

  const reposQuery = useQuery({
    queryKey: ["repos", activeProject?.id],
    queryFn: () => pipelineApi.listRepositories(activeProject!.id),
    enabled: Boolean(activeProject?.id),
  });

  const executionsQuery = useQuery({
    queryKey: ["executions", activeProject?.id],
    queryFn: () => pipelineApi.listExecutions(activeProject!.id, 0, 20),
    enabled: Boolean(activeProject?.id),
  });

  const detailQuery = useQuery({
    queryKey: ["execution-detail", selectedExecutionId],
    queryFn: () => pipelineApi.getExecution(selectedExecutionId!),
    enabled: Boolean(selectedExecutionId),
  });

  const triggerMutation = useMutation({
    mutationFn: (repositoryId: string) => pipelineApi.trigger(repositoryId, { branch }),
    onSuccess: (created) => {
      setSelectedExecutionId(created.id);
      queryClient.invalidateQueries({ queryKey: ["executions", activeProject?.id] });
    },
  });

  const rerunMutation = useMutation({
    mutationFn: (executionId: string) => pipelineApi.rerun(executionId),
    onSuccess: (created) => {
      setSelectedExecutionId(created.id);
      queryClient.invalidateQueries({ queryKey: ["executions", activeProject?.id] });
    },
  });

  const firstRepo = reposQuery.data?.[0] ?? null;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold text-slate-50">Pipelines & Live Build Logs</h1>
          <p className="mt-1 text-sm text-slate-400">
            Trigger mapped Jenkins pipelines, inspect stage timelines, and stream console logs via SSE.
          </p>
        </div>

        {canTriggerPipeline && firstRepo && (
          <div className="flex items-center gap-2">
            <input
              type="text"
              value={branch}
              onChange={(e) => setBranch(e.target.value)}
              placeholder="branch"
              className="w-40 rounded-lg border border-border-subtle bg-surface px-3 py-2 font-mono text-xs text-slate-100"
            />
            <button
              type="button"
              disabled={triggerMutation.isPending}
              onClick={() => triggerMutation.mutate(firstRepo.id)}
              className="inline-flex items-center gap-2 rounded-lg bg-accent-strong px-4 py-2 text-xs font-medium text-white hover:bg-accent disabled:opacity-50"
            >
              <Play className="h-3.5 w-3.5" />
              Trigger {firstRepo.name}
            </button>
          </div>
        )}
      </div>

      <section className="overflow-hidden rounded-xl border border-border-subtle bg-surface">
        <table className="w-full text-left text-xs">
          <thead className="border-b border-border-subtle bg-surface-elevated text-slate-400">
            <tr>
              <th className="px-4 py-3">Branch & Commit</th>
              <th className="px-4 py-3">Source</th>
              <th className="px-4 py-3">Jenkins Build</th>
              <th className="px-4 py-3">Status</th>
              <th className="px-4 py-3 text-right">Actions</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-border-subtle">
            {(executionsQuery.data?.items ?? []).length === 0 ? (
              <tr>
                <td colSpan={5} className="px-4 py-8 text-center text-slate-400">
                  No pipeline executions found for this project.
                </td>
              </tr>
            ) : (
              executionsQuery.data!.items.map((exec) => (
                <tr
                  key={exec.id}
                  onClick={() => setSelectedExecutionId(exec.id)}
                  className={`cursor-pointer transition hover:bg-surface-elevated/60 ${
                    selectedExecutionId === exec.id ? "bg-accent/10" : ""
                  }`}
                >
                  <td className="px-4 py-3 font-mono text-slate-100">
                    {exec.branch} · {exec.commitSha.slice(0, 8)}
                  </td>
                  <td className="px-4 py-3 text-slate-300">{exec.triggerSource}</td>
                  <td className="px-4 py-3 font-mono text-slate-300">
                    {exec.jenkinsBuildNumber ? `#${exec.jenkinsBuildNumber}` : exec.jenkinsQueueId ? `Q:${exec.jenkinsQueueId}` : "—"}
                  </td>
                  <td className="px-4 py-3">
                    <StatusBadge status={exec.status} />
                  </td>
                  <td className="px-4 py-3 text-right">
                    {canTriggerPipeline && (
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          rerunMutation.mutate(exec.id);
                        }}
                        className="inline-flex items-center gap-1 rounded border border-border-subtle px-2.5 py-1 text-slate-200 hover:border-accent"
                      >
                        <RefreshCw className="h-3 w-3" />
                        Rerun
                      </button>
                    )}
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </section>

      {detailQuery.data && detailQuery.data.stages.length > 0 && (
        <section className="rounded-xl border border-border-subtle bg-surface p-5">
          <h2 className="mb-3 text-xs font-semibold uppercase tracking-wider text-slate-400">
            Stage Timeline
          </h2>
          <div className="flex flex-wrap gap-3">
            {detailQuery.data.stages.map((stage) => (
              <div
                key={stage.id}
                className="flex items-center gap-2 rounded-lg border border-border-subtle bg-canvas px-3 py-2 text-xs"
              >
                <span className="font-medium text-slate-100">{stage.stageName}</span>
                <StatusBadge status={stage.status} />
                {stage.durationMs != null && (
                  <span className="font-mono text-slate-400">{stage.durationMs}ms</span>
                )}
              </div>
            ))}
          </div>
        </section>
      )}

      <LogTerminal executionId={selectedExecutionId} />
    </div>
  );
}
