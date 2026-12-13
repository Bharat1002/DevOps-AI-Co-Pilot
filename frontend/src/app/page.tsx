import { Activity, ShieldCheck, Terminal, Wrench } from "lucide-react";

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
    endpoint: "/health",
    icon: Activity,
  },
  {
    name: "Data & Ephemeral Bus",
    stack: "PostgreSQL 18 (uuidv7) · Flyway V1–V6 · Valkey 9.2",
    endpoint: "docker compose --profile infra",
    icon: Terminal,
  },
  {
    name: "Delivery Runtime",
    stack: "Jenkins LTS · registry:3 · docker-socket-proxy",
    endpoint: "docker compose --profile ci",
    icon: Wrench,
  },
] as const;

export default function HomePage() {
  return (
    <main className="mx-auto flex min-h-screen max-w-5xl flex-col justify-center px-6 py-16">
      <div className="mb-10 space-y-4">
        <span className="inline-flex items-center gap-2 rounded-full border border-border-subtle bg-surface px-3 py-1 text-xs font-medium text-accent">
          Milestone M1 · Foundation Active
        </span>
        <h1 className="text-4xl font-semibold tracking-tight text-slate-50 sm:text-5xl">
          DevOps AI Co-Pilot
        </h1>
        <p className="max-w-2xl text-base leading-relaxed text-slate-300">
          AI advises; the deterministic control plane executes. Evidence-grounded root-cause
          analysis, scoped container deployments, and human-approved rollbacks in one console.
        </p>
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
