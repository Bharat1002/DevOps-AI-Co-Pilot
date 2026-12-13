import { describe, expect, it } from "vitest";
import { ApiClientError } from "../src/lib/api/client";
import { config as proxyConfig } from "../src/proxy";

describe("Frontend M7 core contracts", () => {
  it("preserves RFC 7807 ProblemDetail metadata on ApiClientError", () => {
    const err = new ApiClientError(403, "Forbidden", {
      status: 403,
      title: "Forbidden",
      detail: "Rollback requires DEVOPS_ENGINEER or ADMIN role",
      correlationId: "corr-123",
    });

    expect(err.status).toBe(403);
    expect(err.problem?.correlationId).toBe("corr-123");
    expect(err.message).toBe("Forbidden");
  });

  it("configures Next.js 16 proxy matcher excluding static assets", () => {
    expect(proxyConfig.matcher).toContain("/((?!_next/static|_next/image|favicon.ico).*)");
  });
});
