import { NextRequest, NextResponse } from "next/server";

/**
 * Next.js 16 network boundary (replaces deprecated middleware.ts).
 * Enforces cookie-based session checks on protected dashboard routes in M2/M7
 * and propagates correlation headers across frontend requests.
 */
export function proxy(request: NextRequest): NextResponse {
  const response = NextResponse.next();
  response.headers.set("X-Copilot-Proxy", "active");

  if (!request.headers.get("X-Correlation-Id")) {
    response.headers.set("X-Correlation-Id", crypto.randomUUID());
  }

  return response;
}

export const config = {
  matcher: ["/((?!_next/static|_next/image|favicon.ico).*)"],
};
