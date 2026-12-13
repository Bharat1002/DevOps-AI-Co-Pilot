import { NextRequest, NextResponse } from "next/server";

const PROTECTED_PREFIXES = ["/overview", "/pipelines", "/deployments", "/configs", "/assistant", "/audit"];

/**
 * Next.js 16 network boundary (replaces deprecated middleware.ts).
 * Enforces HttpOnly cookie presence on protected dashboard routes (ADR-004)
 * and propagates correlation headers.
 */
export function proxy(request: NextRequest): NextResponse {
  const { pathname } = request.nextUrl;
  const isProtected = PROTECTED_PREFIXES.some(
    (prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`)
  );

  if (isProtected) {
    const hasAccessCookie = Boolean(request.cookies.get("copilot_access")?.value);
    if (!hasAccessCookie) {
      const loginUrl = new URL("/login", request.url);
      loginUrl.searchParams.set("next", pathname);
      return NextResponse.redirect(loginUrl);
    }
  }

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
