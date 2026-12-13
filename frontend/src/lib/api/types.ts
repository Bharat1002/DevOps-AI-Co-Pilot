export type WorkspaceRole = "VIEWER" | "DEVELOPER" | "DEVOPS_ENGINEER" | "ADMIN";

export interface ProblemDetail {
  type?: string;
  title: string;
  status: number;
  detail: string;
  instance?: string;
  correlationId?: string;
  fieldErrors?: Array<{ field: string; message: string }>;
}

export interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface UserResponse {
  id: string;
  email: string;
  displayName: string;
  status: string;
  createdAt: string;
}

export interface WorkspaceSummary {
  id: string;
  name: string;
  slug: string;
  ownerUserId: string;
  role: WorkspaceRole;
  createdAt: string;
}

export interface MeResponse {
  user: UserResponse;
  workspaces: WorkspaceSummary[];
}

export interface ProjectView {
  id: string;
  workspaceId: string;
  name: string;
  slug: string;
  description: string | null;
  createdAt: string;
}

export interface RepositoryView {
  id: string;
  workspaceId: string;
  projectId: string;
  integrationId: string;
  owner: string;
  name: string;
  defaultBranch: string;
  createdAt: string;
}

export interface StageView {
  id: string;
  stageName: string;
  stageOrder: number;
  status: string;
  durationMs: number | null;
  errorSummary: string | null;
  startedAt: string | null;
  finishedAt: string | null;
}

export interface ExecutionView {
  id: string;
  workspaceId: string;
  repositoryId: string;
  mappingId: string | null;
  triggerSource: string;
  commitSha: string;
  commitMessage: string | null;
  branch: string;
  jenkinsQueueId: number | null;
  jenkinsBuildNumber: number | null;
  jenkinsBuildUrl: string | null;
  status: string;
  logArtifactPath: string | null;
  logByteSize: number | null;
  correlationId: string | null;
  startedAt: string | null;
  finishedAt: string | null;
  createdAt: string;
  stages: StageView[];
}

export interface EnvironmentView {
  id: string;
  workspaceId: string;
  projectId: string;
  name: string;
  targetType: string;
  targetConfig: Record<string, unknown>;
  requiresApproval: boolean;
  createdAt: string;
}

export interface HealthCheckView {
  id: string;
  probeUrl: string;
  httpStatus: number | null;
  latencyMs: number | null;
  containerStatus: string | null;
  restartCount: number;
  healthy: boolean;
  errorExcerpt: string | null;
  checkedAt: string;
}

export interface DeploymentView {
  id: string;
  workspaceId: string;
  projectId: string;
  environmentId: string;
  executionId: string | null;
  imageRepository: string;
  imageTag: string;
  imageDigest: string;
  containerId: string | null;
  status: string;
  rollbackOfId: string | null;
  deployedAt: string | null;
  verifiedAt: string | null;
  createdAt: string;
  healthChecks: HealthCheckView[];
}

export interface EvidenceView {
  id: string;
  evidenceCode: string;
  sourceType: string;
  sourceRef: string;
  redactedExcerpt: string;
  observedAt: string;
}

export interface ProbableCause {
  title: string;
  explanation: string;
  confidence: number;
  evidence_ids: string[];
}

export interface SuggestedFix {
  title: string;
  steps: string[];
  patch_hint?: string | null;
}

export interface StructuredRca {
  summary: string;
  failure_category: string;
  severity: string;
  rollback_recommended: boolean;
  probable_causes: ProbableCause[];
  suggested_fixes: SuggestedFix[];
  limitations: string[];
}

export interface AiAnalysisView {
  id: string;
  analysisMode: "LLM" | "RULE_BASED_FALLBACK";
  provider: string;
  model: string;
  promptVersion: string;
  structuredRca: StructuredRca;
  promptTokens: number;
  completionTokens: number;
  estimatedCostUsd: number;
  latencyMs: number;
  createdAt: string;
}

export interface InvestigationDetailView {
  id: string;
  workspaceId: string;
  executionId: string | null;
  deploymentId: string | null;
  status: string;
  failureCategory: string | null;
  severity: string | null;
  errorFingerprint: string | null;
  rollbackRecommended: boolean;
  similarIncidents14d: number;
  createdAt: string;
  completedAt: string | null;
  evidence: EvidenceView[];
  latestAnalysis: AiAnalysisView | null;
}

export interface DoraMetricsResponse {
  projectId: string;
  windowDays: number;
  totalDeployments: number;
  healthyDeployments: number;
  failedOrDegradedDeployments: number;
  deploymentFrequencyPerDay: number;
  changeFailureRatePercent: number;
  meanLeadTimeSeconds: number;
  meanTimeToRecoverySeconds: number;
}

export interface AuditEventView {
  id: string;
  workspaceId: string;
  actorUserId: string | null;
  action: string;
  resourceType: string;
  resourceId: string | null;
  outcome: string;
  correlationId: string | null;
  metadata: Record<string, unknown>;
  createdAt: string;
}

export interface AssistantQueryView {
  id: string;
  workspaceId: string;
  question: string;
  toolsInvoked: Array<{ toolName?: string; recordCount?: number }>;
  answerMarkdown: string;
  citedResources: Array<{ resourceType: string; resourceId: string; label: string }>;
  tokensUsed: number;
  latencyMs: number;
  createdAt: string;
}

export interface RiskScoreResponse {
  stage: string;
  risk_score: number;
  risk_level: "LOW" | "MEDIUM" | "HIGH" | "CRITICAL";
  factors: Array<{ name: string; points: number; explanation: string }>;
  recommendation: string;
}

export interface LintFindingView {
  code: string;
  severity: "error" | "warning" | "info";
  line: number;
  message: string;
}

export interface ConfigDraftView {
  id: string;
  workspaceId: string;
  repositoryId: string;
  artifactType: "DOCKERFILE" | "JENKINSFILE";
  detectedStack: Record<string, unknown>;
  generatedContent: string;
  diffLines: string[];
  lintEngine: string;
  lintPassed: boolean;
  lintFindings: LintFindingView[];
  status: "DRAFT" | "VALIDATED" | "DISCARDED";
  tokensUsed: number;
  createdAt: string;
}
