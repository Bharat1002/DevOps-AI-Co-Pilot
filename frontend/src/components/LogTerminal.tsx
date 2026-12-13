"use client";

import { useEffect, useRef, useState } from "react";
import { Terminal, Trash2 } from "lucide-react";
import { useExecutionLogStream } from "@/lib/hooks/useSseStream";

export function LogTerminal({ executionId }: { executionId: string | null }) {
  const { lines, state, clear } = useExecutionLogStream(executionId);
  const [autoScroll, setAutoScroll] = useState(true);
  const containerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (autoScroll && containerRef.current) {
      containerRef.current.scrollTop = containerRef.current.scrollHeight;
    }
  }, [lines, autoScroll]);

  return (
    <div className="flex flex-col overflow-hidden rounded-xl border border-border-subtle bg-[#070b16]">
      <div className="flex items-center justify-between border-b border-border-subtle bg-surface px-4 py-2.5">
        <div className="flex items-center gap-2 text-sm font-medium text-slate-200">
          <Terminal className="h-4 w-4 text-accent" />
          <span>Live Build Console (SSE)</span>
          <span
            className={`ml-2 inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-xs ${
              state === "live"
                ? "bg-healthy/15 text-healthy"
                : state === "reconnecting"
                  ? "bg-warning/15 text-warning"
                  : "bg-slate-700/40 text-slate-400"
            }`}
          >
            <span className="h-1.5 w-1.5 rounded-full bg-current" />
            {state}
          </span>
        </div>
        <div className="flex items-center gap-3 text-xs text-slate-400">
          <label className="flex cursor-pointer items-center gap-1.5">
            <input
              type="checkbox"
              checked={autoScroll}
              onChange={(e) => setAutoScroll(e.target.checked)}
              className="accent-accent"
            />
            Auto-scroll
          </label>
          <button
            type="button"
            onClick={clear}
            className="inline-flex items-center gap-1 rounded px-2 py-1 hover:bg-surface-elevated hover:text-slate-200"
          >
            <Trash2 className="h-3.5 w-3.5" />
            Clear
          </button>
        </div>
      </div>

      <div
        ref={containerRef}
        className="h-72 overflow-y-auto p-4 font-mono text-xs leading-relaxed text-slate-300"
      >
        {!executionId ? (
          <p className="text-slate-500">Select a pipeline execution to stream live build logs.</p>
        ) : lines.length === 0 ? (
          <p className="text-slate-500">Waiting for log chunks over Valkey SSE stream...</p>
        ) : (
          lines.map((line, idx) => (
            <div key={idx} className="whitespace-pre-wrap break-all">
              <span className="mr-3 select-none text-slate-600">{String(idx + 1).padStart(4, " ")}</span>
              <span>{line}</span>
            </div>
          ))
        )}
      </div>
    </div>
  );
}
