import { API_BASE } from './api'

export type ResumeDocument = {
  id: string; title: string; content: string; kind: 'MASTER' | 'VERSION'; sourceId: string | null
  reviewId: string | null; revision: number; createdAt: string; updatedAt: string
}
export type Workspace = { documents: ResumeDocument[]; reviews: { id: string; jobTitle: string; createdAt: string }[] }
export type ResumeArtifact = { id: string; title: string; source: 'DOCUMENT' | 'PDF' | 'EDITED'; documentId: string | null; documentRevision: number; layout: string; pages: number; size: number; sha256: string; createdAt: string }
export const platforms = [
  { id: 'boss', name: 'Boss直聘', description: '搜索条件、AI 沟通、图片附件与黑名单' },
  { id: 'liepin', name: '猎聘', description: '地区与薪资、登录、任务和岗位分析' },
  { id: '51job', name: '51job', description: '城市与薪资、多关键词、任务与岗位分析' },
  { id: 'zhilian', name: '智联招聘', description: '搜索条件、登录、任务与岗位分析' },
  { id: 'linkedin', name: '领英', description: 'Easy Apply、独立简历、问答与人工确认' },
] as const

export async function workspaceRequest<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(`${API_BASE}${path}`, { cache: 'no-store', ...init })
  if (!response.ok) {
    const error = await response.json().catch(() => null)
    throw new Error(error?.message || `请求失败（${response.status}），请重试`)
  }
  return response.json()
}
export function documentUrl(document: ResumeDocument) {
  return document.kind === 'MASTER' ? `/resume?source=${encodeURIComponent(document.id)}` : `/resume?document=${encodeURIComponent(document.id)}`
}
export function timeLabel(value: string) {
  return new Date(value).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}
