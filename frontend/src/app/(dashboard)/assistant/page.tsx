"use client";

import Link from "next/link";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Bot, Send, ShieldCheck, Wrench } from "lucide-react";
import { useWorkspaceContext } from "@/components/AppShell";
import { ApiClientError, assistantApi } from "@/lib/api/client";

const SAMPLE_PROMPTS = [
  "Which deployments failed in staging this week and why?",
  "Compare recent pipeline runs and highlight failures.",
  "Summarize the latest AI root-cause investigations.",
];

export default function AssistantPage() {
  const queryClient = useQueryClient();
  const { activeWorkspace } = useWorkspaceContext();
  const [question, setQuestion] = useState("");
  const [error, setError] = useState<string | null>(null);

  const historyQuery = useQuery({
    queryKey: ["assistant-history", activeWorkspace?.id],
    queryFn: () => assistantApi.history(activeWorkspace!.id, 0, 20),
    enabled: Boolean(activeWorkspace?.id),
  });

  const askMutation = useMutation({
    mutationFn: (q: string) => assistantApi.ask(activeWorkspace!.id, q),
    onSuccess: () => {
      setQuestion("");
      setError(null);
      queryClient.invalidateQueries({ queryKey: ["assistant-history", activeWorkspace?.id] });
    },
    onError: (err) => {
      setError(err instanceof ApiClientError ? err.message : "Assistant query failed.");
    },
  });

  function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!activeWorkspace || question.trim().length < 2) return;
    askMutation.mutate(question.trim());
  }

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      <div className="flex items-start justify-between gap-4">
        <div>
          <h1 className="flex items-center gap-2.5 text-2xl font-semibold text-slate-50">
            <Bot className="h-6 w-6 text-accent" />
            Constrained AI Co-Pilot Assistant
          </h1>
          <p className="mt-1 text-sm text-slate-400">
            Control-plane-mediated read-only queries strictly scoped to your active workspace (zero direct DB access in AI service).
          </p>
        </div>
        <span className="inline-flex items-center gap-1.5 rounded-full border border-healthy/30 bg-healthy/10 px-3 py-1 text-xs text-healthy">
          <ShieldCheck className="h-3.5 w-3.5" />
          Read-Only Guardrails
        </span>
      </div>

      <form onSubmit={handleSubmit} className="space-y-3 rounded-xl border border-border-subtle bg-surface p-4">
        <div className="flex gap-2">
          <input
            type="text"
            value={question}
            onChange={(e) => setQuestion(e.target.value)}
            placeholder="Ask about failed deployments, pipeline builds, RCA summaries, or curated metrics..."
            className="flex-1 rounded-lg border border-border-subtle bg-canvas px-4 py-2.5 text-sm text-slate-100"
          />
          <button
            type="submit"
            disabled={!activeWorkspace || askMutation.isPending || question.trim().length < 2}
            className="inline-flex items-center gap-2 rounded-lg bg-accent-strong px-4 py-2.5 text-sm font-medium text-white hover:bg-accent disabled:opacity-40"
          >
            <Send className="h-4 w-4" />
            {askMutation.isPending ? "Querying..." : "Ask"}
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          {SAMPLE_PROMPTS.map((sample) => (
            <button
              key={sample}
              type="button"
              onClick={() => setQuestion(sample)}
              className="rounded-md border border-border-subtle bg-canvas px-2.5 py-1 text-xs text-slate-300 hover:border-accent/60 hover:text-accent"
            >
              {sample}
            </button>
          ))}
        </div>

        {error && <p className="text-xs text-danger">{error}</p>}
      </form>

      <section className="space-y-4">
        {(historyQuery.data?.items ?? []).length === 0 ? (
          <div className="rounded-xl border border-border-subtle bg-surface p-8 text-center text-sm text-slate-400">
            Ask a question above to run a workspace-scoped operational query.
          </div>
        ) : (
          historyQuery.data!.items.map((item) => (
            <article key={item.id} className="space-y-3 rounded-xl border border-border-subtle bg-surface p-5">
              <div className="flex items-start justify-between gap-3">
                <h2 className="text-sm font-semibold text-slate-100">{item.question}</h2>
                <span className="shrink-0 font-mono text-[11px] text-slate-500">
                  {item.latencyMs}ms · {item.tokensUsed} tok
                </span>
              </div>

              {item.toolsInvoked.length > 0 && (
                <div className="flex flex-wrap gap-2">
                  {item.toolsInvoked.map((tool, idx) => (
                    <span
                      key={idx}
                      className="inline-flex items-center gap-1 rounded border border-border-subtle bg-canvas px-2 py-0.5 font-mono text-[11px] text-slate-300"
                    >
                      <Wrench className="h-3 w-3 text-accent" />
                      {tool.toolName} ({tool.recordCount ?? 0})
                    </span>
                  ))}
                </div>
              )}

              {/* Render assistant markdown strictly as safe plain text / whitespace-pre-wrap (never dangerouslySetInnerHTML) */}
              <div className="whitespace-pre-wrap rounded-lg border border-border-subtle bg-canvas p-4 text-xs leading-relaxed text-slate-200">
                {item.answerMarkdown}
              </div>

              {item.citedResources.length > 0 && (
                <div className="flex flex-wrap items-center gap-2 pt-1">
                  <span className="text-[11px] font-medium text-slate-400">Cited records:</span>
                  {item.citedResources.map((res, idx) => {
                    const href =
                      res.resourceType === "PIPELINE_EXECUTION" ? "/pipelines" : "/deployments";
                    return (
                      <Link
                        key={idx}
                        href={href}
                        className="rounded border border-accent/30 bg-accent/10 px-2 py-0.5 font-mono text-[11px] text-accent hover:bg-accent/20"
                      >
                        {res.resourceType}: {res.label}
                      </Link>
                    );
                  })}
                </div>
              )}
            </article>
          ))
        )}
      </section>
    </div>
  );
}
