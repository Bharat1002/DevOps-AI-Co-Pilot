import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "DevOps AI Co-Pilot",
  description:
    "Deterministic DevOps control plane with evidence-grounded, guardrail-enforced AI investigations.",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="en">
      <body className="min-h-screen antialiased">{children}</body>
    </html>
  );
}
