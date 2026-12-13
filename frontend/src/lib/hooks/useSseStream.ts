"use client";

import { useEffect, useState } from "react";
import { API_BASE_URL } from "@/lib/api/client";

export type StreamState = "idle" | "connecting" | "live" | "reconnecting";

export function useExecutionLogStream(executionId: string | null) {
  const [lines, setLines] = useState<string[]>([]);
  const [state, setState] = useState<StreamState>("idle");

  useEffect(() => {
    if (!executionId) {
      setLines([]);
      setState("idle");
      return;
    }

    setLines([]);
    setState("connecting");

    const source = new EventSource(
      `${API_BASE_URL}/api/v1/pipeline-executions/${executionId}/logs/stream`,
      { withCredentials: true }
    );

    source.addEventListener("connected", () => {
      setState("live");
    });

    source.addEventListener("log", (event) => {
      setState("live");
      try {
        const parsed = JSON.parse((event as MessageEvent).data) as { chunk?: string };
        if (parsed.chunk) {
          const newLines = parsed.chunk.split(/\r?\n/);
          setLines((prev) => [...prev, ...newLines]);
        }
      } catch {
        setLines((prev) => [...prev, String((event as MessageEvent).data)]);
      }
    });

    source.onerror = () => {
      setState("reconnecting");
    };

    return () => {
      source.close();
      setState("idle");
    };
  }, [executionId]);

  return { lines, state, clear: () => setLines([]) };
}
