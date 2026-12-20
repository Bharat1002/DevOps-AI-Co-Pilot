"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ShieldCheck } from "lucide-react";
import { ApiClientError, authApi } from "@/lib/api/client";

export default function LoginPage() {
  const router = useRouter();
  const [mode, setMode] = useState<"login" | "register">("login");
  const [allowPublicRegistration, setAllowPublicRegistration] = useState(false);
  const [email, setEmail] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [password, setPassword] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    authApi
      .config()
      .then((cfg) => {
        setAllowPublicRegistration(Boolean(cfg.allowPublicRegistration));
        if (!cfg.allowPublicRegistration) {
          setMode("login");
        }
      })
      .catch(() => {
        setAllowPublicRegistration(false);
      });
  }, []);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      if (mode === "login") {
        await authApi.login({ email, password });
      } else {
        await authApi.register({ email, displayName, password });
      }
      router.replace("/overview");
    } catch (err) {
      setError(err instanceof ApiClientError ? err.message : "Authentication failed.");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="flex min-h-screen items-center justify-center bg-canvas px-4">
      <div className="w-full max-w-md rounded-2xl border border-border-subtle bg-surface p-8 shadow-2xl">
        <div className="mb-6 flex items-center gap-3">
          <div className="rounded-xl bg-accent/15 p-2.5 text-accent">
            <ShieldCheck className="h-6 w-6" />
          </div>
          <div>
            <h1 className="text-xl font-semibold text-slate-50">DevOps AI Co-Pilot</h1>
            <p className="text-xs text-slate-400">HttpOnly Cookie Session · Double-Submit CSRF</p>
          </div>
        </div>

        {allowPublicRegistration && (
          <div className="mb-6 grid grid-cols-2 rounded-lg border border-border-subtle bg-canvas p-1 text-xs font-medium">
            <button
              type="button"
              onClick={() => setMode("login")}
              className={`rounded-md py-1.5 transition ${
                mode === "login" ? "bg-surface-elevated text-white" : "text-slate-400"
              }`}
            >
              Sign In
            </button>
            <button
              type="button"
              onClick={() => setMode("register")}
              className={`rounded-md py-1.5 transition ${
                mode === "register" ? "bg-surface-elevated text-white" : "text-slate-400"
              }`}
            >
              Create Account
            </button>
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          {mode === "register" && (
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">Display Name</label>
              <input
                type="text"
                required
                minLength={2}
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="Bharat SRE"
                className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 text-sm text-slate-100"
              />
            </div>
          )}

          <div>
            <label className="mb-1 block text-xs font-medium text-slate-300">Email</label>
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="engineer@copilot.dev"
              className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 text-sm text-slate-100"
            />
          </div>

          <div>
            <label className="mb-1 block text-xs font-medium text-slate-300">Password</label>
            <input
              type="password"
              required
              minLength={8}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="••••••••"
              className="w-full rounded-lg border border-border-subtle bg-canvas px-3 py-2 text-sm text-slate-100"
            />
          </div>

          {error && <p className="rounded-lg bg-danger/15 px-3 py-2 text-xs text-danger">{error}</p>}

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-lg bg-accent-strong py-2.5 text-sm font-medium text-white transition hover:bg-accent disabled:opacity-50"
          >
            {submitting ? "Working..." : mode === "login" ? "Sign In" : "Create Account"}
          </button>
        </form>
      </div>
    </main>
  );
}
