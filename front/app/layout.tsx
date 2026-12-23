"use client";

import "./globals.css";
import WorkspaceShell from "./components/WorkspaceShell";
import "./workspace.css";
import "./flow.css";
import { ThemeProvider } from "next-themes";
import { publicPath } from "@/lib/api";

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="zh-CN" suppressHydrationWarning>
      <head>
        <title>Get Jobs · 求职工作台</title>
        <meta name="description" content="整理经历、制作岗位简历、编辑 PDF 与管理招聘平台投递" />
        <link rel="icon" href={publicPath('/app-icon.svg')} type="image/svg+xml" />
      </head>
      <body suppressHydrationWarning>
        <ThemeProvider
          attribute="class"
          defaultTheme="light"
          enableSystem={false}
        >
          <WorkspaceShell>{children}</WorkspaceShell>
        </ThemeProvider>
      </body>
    </html>
  );
}
