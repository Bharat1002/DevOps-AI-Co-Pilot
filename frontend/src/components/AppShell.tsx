"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import {
  Activity,
  Bot,
  FileCode2,
  GitBranch,
  LayoutDashboard,
  LogOut,
  Rocket,
  ScrollText,
  ShieldCheck,
} from "lucide-react";
import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { authApi, workspaceApi } from "@/lib/api/client";
import type { ProjectView, WorkspaceRole, WorkspaceSummary } from "@/lib/api/types";

interface WorkspaceContextValue {
  workspaces: WorkspaceSummary[];
  activeWorkspace: WorkspaceSummary | null;
  setActiveWorkspaceId: (id: string) => void;
  projects: ProjectView[];
  activeProject: ProjectView | null;
  setActiveProjectId: (id: string) => void;
  canApproveRollback: boolean;
  canTriggerPipeline: boolean;
  role: WorkspaceRole | null;
}

const WorkspaceContext = createContext<WorkspaceContextValue>({
  workspaces: [],
  activeWorkspace: null,
  setActiveWorkspaceId: () => {},
  projects: [],
  activeProject: null,
  setActiveProjectId: () => {},
  canApproveRollback: false,
  canTriggerPipeline: false,
  role: null,
});

export function useWorkspaceContext() {
  return useContext(WorkspaceContext);
}

const NAV_ITEMS = [
  { href: "/overview", label: "Overview & DORA", icon: LayoutDashboard },
  { href: "/pipelines", label: "Pipelines & Logs", icon: GitBranch },
  { href: "/deployments", label: "Deployments & RCA", icon: Rocket },
  { href: "/configs", label: "Config Drafter", icon: FileCode2 },
  { href: "/assistant", label: "AI Assistant", icon: Bot },
  { href: "/audit", label: "Audit Trail", icon: ScrollText },
] as const;

export function AppShell({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const router = useRouter();
  const [selectedWorkspaceId, setSelectedWorkspaceId] = useState<string>("");
  const [selectedProjectId, setSelectedProjectId] = useState<string>("");

  const meQuery = useQuery({
    queryKey: ["auth", "me"],
    queryFn: authApi.me,
    retry: false,
  });

  useEffect(() => {
    if (meQuery.isError) {
      router.replace("/login");
    }
  }, [meQuery.isError, router]);

  const workspaces = meQuery.data?.workspaces ?? [];
  const activeWorkspace =
    workspaces.find((w) => w.id === selectedWorkspaceId) ?? workspaces[0] ?? null;

  const projectsQuery = useQuery({
    queryKey: ["projects", activeWorkspace?.id],
    queryFn: () => workspaceApi.listProjects(activeWorkspace!.id),
    enabled: Boolean(activeWorkspace?.id),
  });

  const projects = projectsQuery.data ?? [];
  const activeProject =
    projects.find((p) => p.id === selectedProjectId) ?? projects[0] ?? null;

  const role = activeWorkspace?.role ?? null;
  const canApproveRollback = role === "ADMIN" || role === "DEVOPS_ENGINEER";
  const canTriggerPipeline = canApproveRollback || role === "DEVELOPER";

  async function handleLogout() {
    try {
      await authApi.logout();
    } finally {
      router.replace("/login");
    }
  }

  return (
    <WorkspaceContext.Provider
      value={{
        workspaces,
        activeWorkspace,
        setActiveWorkspaceId: setSelectedWorkspaceId,
        projects,
        activeProject,
        setActiveProjectId: setSelectedProjectId,
        canApproveRollback,
        canTriggerPipeline,
        role,
      }}
    >
      <div className="flex min-h-screen bg-canvas text-slate-100">
        <aside className="flex w-64 shrink-0 flex-col border-r border-border-subtle bg-surface">
          <div className="flex items-center gap-2.5 border-b border-border-subtle px-5 py-4">
            <div className="rounded-lg bg-accent/15 p-1.5 text-accent">
              <ShieldCheck className="h-5 w-5" />
            </div>
            <div>
              <p className="text-sm font-semibold text-slate-50">DevOps AI Co-Pilot</p>
              <p className="text-[11px] text-slate-400">Control Plane Console</p>
            </div>
          </div>

          <div className="space-y-3 border-b border-border-subtle p-4">
            <div>
              <label className="mb-1 block text-[11px] font-medium uppercase tracking-wider text-slate-400">
                Workspace
              </label>
              <select
                value={activeWorkspace?.id ?? ""}
                onChange={(e) => {
                  setSelectedWorkspaceId(e.target.value);
                  setSelectedProjectId("");
                }}
                className="w-full rounded-lg border border-border-subtle bg-canvas px-2.5 py-1.5 text-xs text-slate-100"
              >
                {workspaces.length === 0 ? (
                  <option value="">No workspaces yet</option>
                ) : (
                  workspaces.map((ws) => (
                    <option key={ws.id} value={ws.id}>
                      {ws.name} ({ws.role})
                    </option>
                  ))
                )}
              </select>
            </div>

            <div>
              <label className="mb-1 block text-[11px] font-medium uppercase tracking-wider text-slate-400">
                Project
              </label>
              <select
                value={activeProject?.id ?? ""}
                onChange={(e) => setSelectedProjectId(e.target.value)}
                className="w-full rounded-lg border border-border-subtle bg-canvas px-2.5 py-1.5 text-xs text-slate-100"
              >
                {projects.length === 0 ? (
                  <option value="">No projects</option>
                ) : (
                  projects.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.name}
                    </option>
                  ))
                )}
              </select>
            </div>
          </div>

          <nav className="flex-1 space-y-1 p-3">
            {NAV_ITEMS.map((item) => {
              const Icon = item.icon;
              const active = pathname === item.href;
              return (
                <Link
                  key={item.href}
                  href={item.href}
                  className={`flex items-center gap-2.5 rounded-lg px-3 py-2 text-sm font-medium transition ${
                    active
                      ? "bg-accent/15 text-accent"
                      : "text-slate-300 hover:bg-surface-elevated hover:text-slate-100"
                  }`}
                >
                  <Icon className="h-4 w-4" />
                  {item.label}
                </Link>
              );
            })}
          </nav>

          <div className="border-t border-border-subtle p-4">
            <div className="mb-3 flex items-center gap-2 text-xs text-slate-300">
              <Activity className="h-3.5 w-3.5 text-healthy" />
              <span className="truncate">{meQuery.data?.user.email ?? "Loading..."}</span>
            </div>
            <button
              type="button"
              onClick={handleLogout}
              className="flex w-full items-center justify-center gap-2 rounded-lg border border-border-subtle px-3 py-1.5 text-xs font-medium text-slate-300 hover:bg-surface-elevated hover:text-white"
            >
              <LogOut className="h-3.5 w-3.5" />
              Sign out
            </button>
          </div>
        </aside>

        <main className="flex-1 overflow-y-auto p-8">{children}</main>
      </div>
    </WorkspaceContext.Provider>
  );
}
