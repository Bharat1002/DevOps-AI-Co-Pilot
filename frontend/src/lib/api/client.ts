import type {
  AssistantQueryView,
  AuditEventView,
  ConfigDraftView,
  DeploymentView,
  DoraMetricsResponse,
  EnvironmentView,
  ExecutionView,
  InvestigationDetailView,
  MeResponse,
  PageResponse,
  ProblemDetail,
  ProjectView,
  RepositoryView,
  RiskScoreResponse,
  UserResponse,
  WorkspaceSummary,
} from "./types";

export const API_BASE_URL =
  process.env.NEXT_PUBLIC_API_BASE_URL?.replace(/\/+$/, "") ?? "http://localhost:8080";

export class ApiClientError extends Error {
  readonly status: number;
  readonly problem?: ProblemDetail;

  constructor(status: number, message: string, problem?: ProblemDetail) {
    super(message);
    this.status = status;
    this.problem = problem;
  }
}

export function readCookie(name: string): string | null {
  if (typeof document === "undefined") {
    return null;
  }
  const match = document.cookie
    .split("; ")
    .find((row) => row.startsWith(`${name}=`));
  return match ? decodeURIComponent(match.slice(name.length + 1)) : null;
}

async function apiFetch<T>(
  path: string,
  options: RequestInit & { idempotencyKey?: string; skipRefreshRetry?: boolean } = {}
): Promise<T> {
  const { idempotencyKey, skipRefreshRetry, headers: extraHeaders, ...rest } = options;
  const method = (rest.method ?? "GET").toUpperCase();
  const headers = new Headers(extraHeaders);

  if (!headers.has("Content-Type") && rest.body) {
    headers.set("Content-Type", "application/json");
  }
  if (!["GET", "HEAD", "OPTIONS"].includes(method)) {
    const xsrf = readCookie("XSRF-TOKEN");
    if (xsrf) {
      headers.set("X-XSRF-TOKEN", xsrf);
    }
  }
  if (idempotencyKey) {
    headers.set("Idempotency-Key", idempotencyKey);
  }

  const res = await fetch(`${API_BASE_URL}${path}`, {
    ...rest,
    method,
    headers,
    credentials: "include",
  });

  // Transparent single retry via rotating HttpOnly refresh token on 401
  if (res.status === 401 && !skipRefreshRetry && !path.startsWith("/api/v1/auth/")) {
    const refreshed = await fetch(`${API_BASE_URL}/api/v1/auth/refresh`, {
      method: "POST",
      credentials: "include",
    });
    if (refreshed.ok) {
      return apiFetch<T>(path, { ...options, skipRefreshRetry: true });
    }
  }

  if (res.status === 204) {
    return undefined as T;
  }

  const text = await res.text();
  const parsed = text ? JSON.parse(text) : undefined;

  if (!res.ok) {
    const problem = parsed as ProblemDetail | undefined;
    throw new ApiClientError(
      res.status,
      problem?.detail ?? problem?.title ?? `Request failed with status ${res.status}`,
      problem
    );
  }

  return parsed as T;
}

export const authApi = {
  config: () => apiFetch<{ allowPublicRegistration: boolean }>("/api/v1/auth/config"),
  register: (payload: { email: string; displayName: string; password: string }) =>
    apiFetch<UserResponse>("/api/v1/auth/register", {
      method: "POST",
      body: JSON.stringify(payload),
    }),
  login: (payload: { email: string; password: string }) =>
    apiFetch<UserResponse>("/api/v1/auth/login", {
      method: "POST",
      body: JSON.stringify(payload),
    }),
  logout: () => apiFetch<void>("/api/v1/auth/logout", { method: "POST" }),
  me: () => apiFetch<MeResponse>("/api/v1/auth/me"),
};

export const workspaceApi = {
  listWorkspaces: () => apiFetch<WorkspaceSummary[]>("/api/v1/workspaces"),
  createWorkspace: (payload: { name: string; slug: string }) =>
    apiFetch<WorkspaceSummary>("/api/v1/workspaces", {
      method: "POST",
      body: JSON.stringify(payload),
    }),
  listProjects: (workspaceId: string) =>
    apiFetch<ProjectView[]>(`/api/v1/workspaces/${workspaceId}/projects`),
  createProject: (workspaceId: string, payload: { name: string; slug: string; description?: string }) =>
    apiFetch<ProjectView>(`/api/v1/workspaces/${workspaceId}/projects`, {
      method: "POST",
      body: JSON.stringify(payload),
    }),
};

export const pipelineApi = {
  listRepositories: (projectId: string) =>
    apiFetch<RepositoryView[]>(`/api/v1/projects/${projectId}/repositories`),
  listExecutions: (projectId: string, page = 0, size = 20) =>
    apiFetch<PageResponse<ExecutionView>>(
      `/api/v1/projects/${projectId}/pipeline-executions?page=${page}&size=${size}`
    ),
  getExecution: (executionId: string) =>
    apiFetch<ExecutionView>(`/api/v1/pipeline-executions/${executionId}`),
  trigger: (
    repositoryId: string,
    payload: { branch: string; commitSha?: string; commitMessage?: string }
  ) =>
    apiFetch<ExecutionView>(`/api/v1/repositories/${repositoryId}/pipelines/trigger`, {
      method: "POST",
      body: JSON.stringify(payload),
      idempotencyKey: crypto.randomUUID(),
    }),
  rerun: (executionId: string) =>
    apiFetch<ExecutionView>(`/api/v1/pipeline-executions/${executionId}/rerun`, {
      method: "POST",
      idempotencyKey: crypto.randomUUID(),
    }),
};

export const deploymentApi = {
  listEnvironments: (projectId: string) =>
    apiFetch<EnvironmentView[]>(`/api/v1/projects/${projectId}/environments`),
  listDeployments: (projectId: string, page = 0, size = 20) =>
    apiFetch<PageResponse<DeploymentView>>(
      `/api/v1/projects/${projectId}/deployments?page=${page}&size=${size}`
    ),
  getDeployment: (deploymentId: string) =>
    apiFetch<DeploymentView>(`/api/v1/deployments/${deploymentId}`),
  listRollbackCandidates: (deploymentId: string) =>
    apiFetch<DeploymentView[]>(`/api/v1/deployments/${deploymentId}/rollback-candidates`),
  rollback: (
    deploymentId: string,
    payload: { targetDeploymentId: string; confirmationToken: string; reason: string }
  ) =>
    apiFetch<DeploymentView>(`/api/v1/deployments/${deploymentId}/rollback`, {
      method: "POST",
      body: JSON.stringify(payload),
      idempotencyKey: crypto.randomUUID(),
    }),
  getRisk: (deploymentId: string) =>
    apiFetch<RiskScoreResponse>(`/api/v1/deployments/${deploymentId}/risk`),
  markdownReportUrl: (deploymentId: string) =>
    `${API_BASE_URL}/api/v1/deployments/${deploymentId}/report?format=markdown`,
};

export const assistantApi = {
  ask: (workspaceId: string, question: string) =>
    apiFetch<AssistantQueryView>(`/api/v1/workspaces/${workspaceId}/assistant/query`, {
      method: "POST",
      body: JSON.stringify({ question }),
    }),
  history: (workspaceId: string, page = 0, size = 20) =>
    apiFetch<PageResponse<AssistantQueryView>>(
      `/api/v1/workspaces/${workspaceId}/assistant/history?page=${page}&size=${size}`
    ),
};

export const investigationApi = {
  listByProject: (projectId: string, page = 0, size = 20) =>
    apiFetch<PageResponse<InvestigationDetailView>>(
      `/api/v1/projects/${projectId}/investigations?page=${page}&size=${size}`
    ),
  getInvestigation: (investigationId: string) =>
    apiFetch<InvestigationDetailView>(`/api/v1/investigations/${investigationId}`),
  triggerForExecution: (executionId: string) =>
    apiFetch<InvestigationDetailView>(`/api/v1/pipeline-executions/${executionId}/investigations`, {
      method: "POST",
    }),
  triggerForDeployment: (deploymentId: string) =>
    apiFetch<InvestigationDetailView>(`/api/v1/deployments/${deploymentId}/investigations`, {
      method: "POST",
    }),
};

export const metricsApi = {
  dora: (projectId: string, days = 30) =>
    apiFetch<DoraMetricsResponse>(`/api/v1/projects/${projectId}/dora-metrics?days=${days}`),
};

export const auditApi = {
  list: (workspaceId: string, page = 0, size = 30) =>
    apiFetch<PageResponse<AuditEventView>>(
      `/api/v1/workspaces/${workspaceId}/audit-events?page=${page}&size=${size}`
    ),
};

export const configDraftApi = {
  generate: (
    repositoryId: string,
    payload: {
      artifactType: "DOCKERFILE" | "JENKINSFILE";
      fileTree: string[];
      manifestSnippets: Record<string, string>;
      existingContent?: string;
    }
  ) =>
    apiFetch<ConfigDraftView>(`/api/v1/repositories/${repositoryId}/config-drafts`, {
      method: "POST",
      body: JSON.stringify(payload),
    }),
  list: (repositoryId: string, page = 0, size = 20) =>
    apiFetch<PageResponse<ConfigDraftView>>(
      `/api/v1/repositories/${repositoryId}/config-drafts?page=${page}&size=${size}`
    ),
  discard: (repositoryId: string, draftId: string) =>
    apiFetch<ConfigDraftView>(
      `/api/v1/repositories/${repositoryId}/config-drafts/${draftId}/discard`,
      { method: "POST" }
    ),
};
