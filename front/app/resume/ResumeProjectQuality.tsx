'use client'

import { useEffect, useState } from 'react'
import { API_BASE } from '@/lib/api'
import HelpTip from '@/components/ui/help-tip'

type Report = {
  passed: boolean
  projects: { title: string; line: number; bullets: number[]; percentagePoints: number }[]
  issues: { project: string; line: number; code: string; message: string }[]
}

export default function ResumeProjectQuality({ content, onEdit, busy }: { content: string; onEdit: () => void; busy: boolean }) {
  const [result, setResult] = useState<{ content: string; report?: Report; error?: string } | null>(null)
  useEffect(() => {
    if (!content.trim()) return
    const controller = new AbortController()
    const timer = setTimeout(async () => {
      try {
        const response = await fetch(`${API_BASE}/api/resumes/project-quality`, {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ content }),
          cache: 'no-store', signal: controller.signal,
        })
        if (!response.ok) throw new Error('当前无法检查生成的经历。')
        const report: Report = await response.json()
        if (!controller.signal.aborted) setResult({ content, report })
      } catch (error) {
        if (!controller.signal.aborted) setResult({ content, error: error instanceof Error ? error.message : '项目检查失败。' })
      }
    }, 400)
    return () => { clearTimeout(timer); controller.abort() }
  }, [content])

  if (!result || result.content !== content) return null
  if (result.error) return <p className="web-notice" role="status">{result.error}</p>
  const report = result.report
  if (!report || !report.projects.length && !report.issues.length) return null
  if (report.passed) return <p className="flow-muted" role="status">项目结构检查通过 · {report.projects.length} 个项目</p>
  const projects = [...new Set(report.issues.map(issue => issue.project))]
  return <details className="web-notice" aria-label="项目规范检查">
    <summary>生成的项目待完善 · {projects.length} 项 <HelpTip label="项目要求">每个生成项目需要 3–4 条工作要点，使用不同的四字能力标签。至少两条要点包含有依据的不同百分比指标。</HelpTip></summary>
    {projects.map(project => <div key={project}><strong>{project}</strong><ul>{report.issues.filter(issue => issue.project === project).map((issue, index) => <li key={`${issue.line}:${issue.code}:${index}`}>第 {issue.line} 行 · {issue.message}</li>)}</ul></div>)}
    <button className="flow-link" disabled={busy} onClick={onEdit}>补充或编辑材料</button>
  </details>
}
