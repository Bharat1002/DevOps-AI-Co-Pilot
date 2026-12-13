"use client";

import { useQuery } from "@tanstack/react-query";
import { useWorkspaceContext } from "@/components/AppShell";
import { StatusBadge } from "@/components/StatusBadge";
import { auditApi } from "@/lib/api/client";

export default function AuditPage() {
  const { activeWorkspace, canApproveRollback } = useWorkspaceContext();

  const auditQuery = useQuery({
    queryKey: ["audit-events", activeWorkspace?.id],
    queryFn: () => auditApi.list(activeWorkspace!.id, 0, 50),
    enabled: Boolean(activeWorkspace?.id) && canApproveRollback,
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-50">Immutable Audit Trail</h1>
        <p className="mt-1 text-sm text-slate-400">
          Every RBAC change, integration mutation, pipeline trigger, deployment, and rollback is logged with its correlation ID.
        </p>
      </div>

      {!canApproveRollback ? (
        <div className="rounded-xl border border-warning/30 bg-warning/10 p-5 text-sm text-warning">
          Audit logs require <span className="font-mono">DEVOPS_ENGINEER</span> or <span className="font-mono">ADMIN</span> workspace role.
        </div>
      ) : (
        <section className="overflow-hidden rounded-xl border border-border-subtle bg-surface">
          <table className="w-full text-left text-xs">
            <thead className="border-b border-border-subtle bg-surface-elevated text-slate-400">
              <tr>
                <th className="px-4 py-3">Timestamp</th>
                <th className="px-4 py-3">Action</th>
                <th className="px-4 py-3">Resource</th>
                <th className="px-4 py-3">Outcome</th>
                <th className="px-4 py-3">Correlation ID</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border-subtle">
              {(auditQuery.data?.items ?? []).length === 0 ? (
                <tr>
                  <td colSpan={5} className="px-4 py-8 text-center text-slate-400">
                    No audit events recorded yet.
                  </td>
                </tr>
              ) : (
                auditQuery.data!.items.map((ev) => (
                  <tr key={ev.id}>
                    <td className="px-4 py-3 font-mono text-slate-400">
                      {new Date(ev.createdAt).toLocaleString()}
                    </td>
                    <td className="px-4 py-3 font-mono font-medium text-slate-100">{ev.action}</td>
                    <td className="px-4 py-3 font-mono text-slate-300">
                      {ev.resourceType} {ev.resourceId ? `(${ev.resourceId.slice(0, 8)})` : ""}
                    </td>
                    <td className="px-4 py-3">
                      <StatusBadge status={ev.outcome} />
                    </td>
                    <td className="px-4 py-3 font-mono text-slate-400">{ev.correlationId ?? "—"}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </section>
      )}
    </div>
  );
}
