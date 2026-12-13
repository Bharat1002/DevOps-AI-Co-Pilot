"use client";

const STATUS_STYLES: Record<string, string> = {
  HEALTHY: "border-healthy/40 bg-healthy/15 text-healthy",
  SUCCEEDED: "border-healthy/40 bg-healthy/15 text-healthy",
  COMPLETED: "border-healthy/40 bg-healthy/15 text-healthy",
  SUCCESS: "border-healthy/40 bg-healthy/15 text-healthy",
  RUNNING: "border-accent/40 bg-accent/15 text-accent",
  DEPLOYING: "border-accent/40 bg-accent/15 text-accent",
  VERIFYING: "border-accent/40 bg-accent/15 text-accent",
  ANALYZING: "border-accent/40 bg-accent/15 text-accent",
  QUEUED: "border-warning/40 bg-warning/15 text-warning",
  PENDING: "border-warning/40 bg-warning/15 text-warning",
  DEGRADED: "border-warning/40 bg-warning/15 text-warning",
  UNSTABLE: "border-warning/40 bg-warning/15 text-warning",
  COMPLETED_FALLBACK: "border-warning/40 bg-warning/15 text-warning",
  FAILED: "border-danger/40 bg-danger/15 text-danger",
  DENIED: "border-danger/40 bg-danger/15 text-danger",
  TIMED_OUT: "border-danger/40 bg-danger/15 text-danger",
  ROLLED_BACK: "border-slate-500/40 bg-slate-500/15 text-slate-300",
  SUPERSEDED: "border-slate-600/40 bg-slate-700/20 text-slate-400",
};

export function StatusBadge({ status }: { status: string }) {
  const style = STATUS_STYLES[status] ?? "border-border-subtle bg-surface-elevated text-slate-300";
  return (
    <span
      className={`inline-flex items-center rounded-full border px-2.5 py-0.5 font-mono text-xs font-medium ${style}`}
    >
      {status}
    </span>
  );
}
