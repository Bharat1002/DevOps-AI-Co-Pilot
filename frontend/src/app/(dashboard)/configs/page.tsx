"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { CheckCircle2, Copy, FileCode2, ShieldAlert, Sparkles, Trash2 } from "lucide-react";
import { useWorkspaceContext } from "@/components/AppShell";
import { StatusBadge } from "@/components/StatusBadge";
import { ApiClientError, configDraftApi, pipelineApi } from "@/lib/api/client";
import type { ConfigDraftView } from "@/lib/api/types";

export default function ConfigDrafterPage() {
  const queryClient = useQueryClient();
  const { activeProject, canTriggerPipeline } = useWorkspaceContext();
  const [selectedRepoId, setSelectedRepoId] = useState<string>("");
  const [artifactType, setArtifactType] = useState<"DOCKERFILE" | "JENKINSFILE">("DOCKERFILE");
  const [fileTreeInput, setFileTreeInput] = useState("package.json\nsrc/server.js\ntests/server.test.js");
  const [existingContent, setExistingContent] = useState("");
  const [activeDraft, setActiveDraft] = useState<ConfigDraftView | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const reposQuery = useQuery({
    queryKey: ["repositories", activeProject?.id],
    queryFn: () => pipelineApi.listRepositories(activeProject!.id),
    enabled: Boolean(activeProject?.id),
  });

  const repos = reposQuery.data ?? [];
  const activeRepoId = selectedRepoId || repos[0]?.id || "";

  const draftsQuery = useQuery({
    queryKey: ["config-drafts", activeRepoId],
    queryFn: () => configDraftApi.list(activeRepoId, 0, 20),
    enabled: Boolean(activeRepoId),
  });

  const generateMutation = useMutation({
    mutationFn: () =>
      configDraftApi.generate(activeRepoId, {
        artifactType,
        fileTree: fileTreeInput
          .split(/\r?\n/)
          .map((s) => s.trim())
          .filter(Boolean),
        manifestSnippets: {},
        existingContent: existingContent.trim() ? existingContent : undefined,
      }),
    onSuccess: (draft) => {
      setError(null);
      setActiveDraft(draft);
      queryClient.invalidateQueries({ queryKey: ["config-drafts", activeRepoId] });
    },
    onError: (err) => {
      setError(err instanceof ApiClientError ? err.message : "Failed to generate config draft.");
    },
  });

  const discardMutation = useMutation({
    mutationFn: (draftId: string) => configDraftApi.discard(activeRepoId, draftId),
    onSuccess: (updated) => {
      if (activeDraft?.id === updated.id) {
        setActiveDraft(updated);
      }
      queryClient.invalidateQueries({ queryKey: ["config-drafts", activeRepoId] });
    },
  });

  const displayedDraft = activeDraft ?? draftsQuery.data?.items[0] ?? null;

  function handleCopy(text: string) {
    navigator.clipboard.writeText(text);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-50">AI Config Drafter & Linter</h1>
        <p className="mt-1 text-sm text-slate-400">
          Generate non-root, pinned-version Dockerfiles and declarative Jenkinsfiles validated by
          Hadolint-compatible static checks before review.
        </p>
      </div>

      <section className="rounded-xl border border-border-subtle bg-surface p-5 space-y-4">
        <div className="grid gap-4 md:grid-cols-3">
          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">Repository</label>
            <select
              value={activeRepoId}
              onChange={(e) => {
                setSelectedRepoId(e.target.value);
                setActiveDraft(null);
              }}
              className="w-full rounded-lg border border-border-subtle bg-surface-elevated px-3 py-2 text-xs text-slate-100"
            >
              {repos.length === 0 && <option value="">No repositories registered</option>}
              {repos.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.owner}/{r.name} ({r.defaultBranch})
                </option>
              ))}
            </select>
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">Artifact Type</label>
            <div className="flex gap-2">
              {(["DOCKERFILE", "JENKINSFILE"] as const).map((kind) => (
                <button
                  key={kind}
                  type="button"
                  onClick={() => setArtifactType(kind)}
                  className={`flex-1 rounded-lg border px-3 py-2 text-xs font-medium transition ${
                    artifactType === kind
                      ? "border-accent bg-accent/15 text-accent"
                      : "border-border-subtle bg-surface-elevated text-slate-300 hover:border-slate-500"
                  }`}
                >
                  {kind === "DOCKERFILE" ? "Dockerfile" : "Jenkinsfile"}
                </button>
              ))}
            </div>
          </div>

          <div className="flex items-end">
            <button
              type="button"
              disabled={!activeRepoId || !canTriggerPipeline || generateMutation.isPending}
              onClick={() => generateMutation.mutate()}
              className="inline-flex w-full items-center justify-center gap-2 rounded-lg bg-accent px-4 py-2 text-xs font-semibold text-slate-950 transition hover:brightness-110 disabled:opacity-50"
            >
              <Sparkles className="h-3.5 w-3.5" />
              {generateMutation.isPending ? "Drafting & Linting..." : "Generate & Lint Draft"}
            </button>
          </div>
        </div>

        <div className="grid gap-4 md:grid-cols-2">
          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">
              Repository File Tree (one path per line)
            </label>
            <textarea
              rows={4}
              value={fileTreeInput}
              onChange={(e) => setFileTreeInput(e.target.value)}
              className="w-full rounded-lg border border-border-subtle bg-surface-elevated p-2.5 font-mono text-xs text-slate-100"
            />
          </div>
          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">
              Existing File (optional — enables unified diff preview)
            </label>
            <textarea
              rows={4}
              value={existingContent}
              onChange={(e) => setExistingContent(e.target.value)}
              placeholder="Paste existing Dockerfile or Jenkinsfile to inspect line-by-line diff..."
              className="w-full rounded-lg border border-border-subtle bg-surface-elevated p-2.5 font-mono text-xs text-slate-100"
            />
          </div>
        </div>

        {error && (
          <p className="rounded-lg border border-danger/40 bg-danger/10 px-3 py-2 text-xs text-danger">
            {error}
          </p>
        )}
      </section>

      {displayedDraft && (
        <section className="space-y-4 rounded-xl border border-border-subtle bg-surface p-5">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2.5">
              <FileCode2 className="h-4 w-4 text-accent" />
              <h2 className="text-sm font-semibold text-slate-100">
                {displayedDraft.artifactType} Draft
              </h2>
              <StatusBadge status={displayedDraft.status} />
              <span
                className={`inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-medium ${
                  displayedDraft.lintPassed
                    ? "bg-success/15 text-success"
                    : "bg-danger/15 text-danger"
                }`}
              >
                {displayedDraft.lintPassed ? (
                  <CheckCircle2 className="h-3 w-3" />
                ) : (
                  <ShieldAlert className="h-3 w-3" />
                )}
                {displayedDraft.lintPassed ? "Lint Passed" : "Lint Findings"} ({displayedDraft.lintEngine})
              </span>
              {Boolean(displayedDraft.detectedStack?.language) && (
                <span className="rounded bg-surface-elevated px-2 py-0.5 font-mono text-[11px] text-slate-300">
                  {String(displayedDraft.detectedStack.language)} /{" "}
                  {String(displayedDraft.detectedStack.framework ?? "standard")}
                </span>
              )}
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => handleCopy(displayedDraft.generatedContent)}
                className="inline-flex items-center gap-1 rounded border border-border-subtle px-2.5 py-1 text-xs text-slate-200 hover:border-accent hover:text-accent"
              >
                <Copy className="h-3 w-3" />
                {copied ? "Copied" : "Copy"}
              </button>
              {canTriggerPipeline && displayedDraft.status !== "DISCARDED" && (
                <button
                  type="button"
                  onClick={() => discardMutation.mutate(displayedDraft.id)}
                  className="inline-flex items-center gap-1 rounded border border-danger/40 px-2.5 py-1 text-xs text-danger hover:bg-danger/10"
                >
                  <Trash2 className="h-3 w-3" />
                  Discard
                </button>
              )}
            </div>
          </div>

          <div className="grid gap-4 lg:grid-cols-2">
            <div>
              <p className="mb-1.5 text-[11px] font-medium uppercase tracking-wider text-slate-400">
                Generated {displayedDraft.artifactType}
              </p>
              <pre className="max-h-96 overflow-auto rounded-lg border border-border-subtle bg-slate-950/80 p-3 font-mono text-xs text-slate-200">
                {displayedDraft.generatedContent}
              </pre>
            </div>

            <div>
              <p className="mb-1.5 text-[11px] font-medium uppercase tracking-wider text-slate-400">
                Unified Diff Preview & Static Lint Findings
              </p>
              <pre className="max-h-60 overflow-auto rounded-lg border border-border-subtle bg-slate-950/80 p-3 font-mono text-xs">
                {(displayedDraft.diffLines.length > 0
                  ? displayedDraft.diffLines
                  : displayedDraft.generatedContent.split("\n").map((l) => `+${l}`)
                ).map((line, idx) => (
                  <div
                    key={idx}
                    className={
                      line.startsWith("+") && !line.startsWith("+++")
                        ? "text-success"
                        : line.startsWith("-") && !line.startsWith("---")
                          ? "text-danger"
                          : "text-slate-400"
                    }
                  >
                    {line}
                  </div>
                ))}
              </pre>

              <div className="mt-3 space-y-1.5">
                {displayedDraft.lintFindings.length === 0 ? (
                  <p className="rounded-lg border border-success/30 bg-success/10 px-3 py-2 text-xs text-success">
                    Zero static lint findings. Ready for human review and PR submission.
                  </p>
                ) : (
                  displayedDraft.lintFindings.map((finding, idx) => (
                    <div
                      key={`${finding.code}-${idx}`}
                      className="rounded-lg border border-border-subtle bg-surface-elevated px-3 py-2 text-xs"
                    >
                      <span className="font-mono font-semibold text-warning">
                        [{finding.code}] L{finding.line}
                      </span>{" "}
                      <span className="text-slate-300">{finding.message}</span>
                    </div>
                  ))
                )}
              </div>
            </div>
          </div>
        </section>
      )}
    </div>
  );
}
