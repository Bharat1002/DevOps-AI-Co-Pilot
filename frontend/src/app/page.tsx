import Link from "next/link";
import { Activity, ArrowRight, ShieldCheck, Terminal, Wrench } from "lucide-react";

const services = [
  {
    name: "Control Plane API",
    stack: "Spring Boot 4.1 · Virtual Threads · OpenAPI 3.1",
    endpoint: "/actuator/health",
    icon: ShieldCheck,
  },
  {
    name: "Isolated AI Engine",
    stack: "FastAPI · Pydantic v2 · Zero Infrastructure Creds",
    endpoint: "/internal/v1/investigations/analyze",
    icon: Activity,
  },
  {
    name: "Data & Realtime Bus",
    stack: "PostgreSQL 18 (uuidv7) · Outbox · Valkey 9.2 SSE",
    endpoint: "/api/v1/pipeline-executions/{id}/logs/stream",
    icon: Terminal,
  },
  {
    name: "Delivery Runtime",
    stack: "Jenkins LTS (JCasC) · registry:3 · docker-socket-proxy",
    endpoint: "/api/v1/deployments/{id}/rollback",
    icon: Wrench,
  },
] as const;

export default function HomePage() {
  return (
    <main className="mx-auto flex min-h-screen max-w-5xl flex-col justify-center px-6 py-16">
      <div className="mb-10 space-y-5">
        <span className="inline-flex items-center gap-2 rounded-full border border-border-subtle bg-surface px-3 py-1 text-xs font-medium text-accent">
          DevOps Control Plane · Evidence-Grounded AI
        </span>
        <h1 className="text-4xl font-semibold tracking-tight text-slate-50 sm:text-5xl">
          DevOps AI Co-Pilot
        </h1>
        <p className="max-w-2xl text-base leading-relaxed text-slate-300">
          AI advises; the deterministic control plane executes. Evidence-grounded root-cause
          analysis, live SSE build logs, scoped container deployments, and approval-gated rollbacks.
        </p>
        <div className="flex flex-wrap gap-3 pt-2">
          <Link
            href="/overview"
            className="inline-flex items-center gap-2 rounded-lg bg-accent-strong px-5 py-2.5 text-sm font-medium text-white transition hover:bg-accent"
          >
            Open Console
            <ArrowRight className="h-4 w-4" />
          </Link>
          <Link
            href="/login"
            className="inline-flex items-center gap-2 rounded-lg border border-border-subtle bg-surface px-5 py-2.5 text-sm font-medium text-slate-200 transition hover:border-accent/60"
          >
            Sign In / Register
          </Link>
        </div>
      </div>

      <section className="grid gap-4 sm:grid-cols-2">
        {services.map((service) => {
          const Icon = service.icon;
          return (
            <div
              key={service.name}
              className="rounded-xl border border-border-subtle bg-surface p-5 transition-colors hover:border-accent/60"
            >
              <div className="mb-3 flex items-center gap-3">
                <div className="rounded-lg bg-surface-elevated p-2 text-accent">
                  <Icon className="h-5 w-5" />
                </div>
                <h2 className="text-base font-medium text-slate-100">{service.name}</h2>
              </div>
              <p className="text-sm text-slate-300">{service.stack}</p>
              <p className="mt-3 font-mono text-xs text-slate-400">{service.endpoint}</p>
            </div>
          );
        })}
      </section>
    </main>
  );
}
