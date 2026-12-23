'use client'

import { Suspense, useEffect, useRef, useState } from 'react'
import Image from 'next/image'
import Link from 'next/link'
import { useRouter, useSearchParams } from 'next/navigation'
import { FileText, LayoutTemplate } from 'lucide-react'
import SidePanel from '@/components/ui/side-panel'
import ArtifactPreview from './ArtifactPreview'
import type { ResumeArtifact } from '@/lib/workspace'
import { BiCheck, BiPlus } from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { API_BASE, publicPath } from '@/lib/api'
import styles from './resume.module.css'
import ResumeProjectPlan, { type ProjectChoice, type ProjectPlan, type SourceProject } from './ResumeProjectPlan'
import ResumeProjectQuality from './ResumeProjectQuality'
import { DEFAULT_LAYOUT, type ResumeLayout, type ResumeTemplate } from './resume-layout'
import ResumeTemplatePicker from './ResumeTemplatePicker'
import ResumePhotoControl from './ResumePhotoControl'
import ResumeResearchCase, { type ResearchHandoff, type ResearchResumeSelection } from './ResumeResearchCase'
import ResumeReferenceAnalysis from './ResumeReferenceAnalysis'
import ExperienceWorkbench from './ExperienceWorkbench'
import OnlineExperience from './OnlineExperience'
import RolePicker from './RolePicker'
import HelpTip from '@/components/ui/help-tip'
import ExperienceTimeline from './ExperienceTimeline'
import { closeWorkspaceView, openWorkspaceView, useWorkspaceLocation } from '../components/ContentArea'
import ResumeTemplateLibrary, { type TemplateTrial } from './ResumeTemplateLibrary'
import templateStyles from './resume-templates.module.css'
import { carryTimeline, timelineVersionSuffix, type TimelineSource } from './experience-timeline'

type ResumeDocument = {
  id: string; title: string; content: string; kind: 'MASTER' | 'VERSION'; sourceId: string | null
  reviewId: string | null; revision: number; createdAt: string; updatedAt: string
}
type Decision = 'PENDING' | 'ACCEPTED' | 'REJECTED'
type Suggestion = { id: number; line: number; before: string; after: string; reason: string; evidenceLines: number[]; decision: Decision; factsConfirmed: boolean }
type Review = {
  id: string; documentId: string; documentRevision: number; sourceContent: string; jobTitle: string
  jobDescription: string; revision: number; createdAt: string; content: string
  matchedKeywords: string[]; missingKeywords: string[]
  factWarnings: Record<string, string[]>
  projects: SourceProject[]; activeSuggestions: number[]; educationCanMove: boolean
  analysis: { summary: string; strengths: string[]; gaps: string[]; questions: string[]; keywords: string[]; suggestions: Suggestion[]; plan: ProjectPlan | null }
}
type ReviewSummary = Pick<Review, 'id' | 'documentId' | 'jobTitle' | 'createdAt'>
type Workspace = { documents: ResumeDocument[]; reviews: ReviewSummary[] }
type GeneratedResume = { markdown: string; context: string }
type LegacyDraft = { experience: string; mode: string; role: string; jd: string; market?: string; cases?: string; result?: GeneratedResume & { title?: string } }
type Draft = { documentId: string; title: string; content: string; revision: number; jobTitle: string; jobDescription: string; targetText?: string; market?: string; caseRefs?: string; step?: number; inputKind?: 'resume' | 'notes'; generated?: GeneratedResume | null; reviewId?: string; template?: string; layout?: ResumeLayout }
type Notice = { kind: 'success' | 'error'; text: string }
type PdfPreview = { layout: string; draftLayout: ResumeLayout | null; title: string; content: string; pages: number; images: string[]; truncated: boolean }
const DRAFT_KEY = 'getjobs.resume.draft.v1'

function workTimelineSources(title: string, content: string, generated?: GeneratedResume | null): TimelineSource[] {
  const sources: TimelineSource[] = content.trim() ? [{ label: title, text: content, arranged: title.includes(timelineVersionSuffix) }] : []
  const body = generated?.markdown.split(/^##\s*核验底稿\s*$/m)[0]
  if (body?.trim() && body.trim() !== content.trim()) sources.push({ label: '生成内容', text: body, generated: true })
  return sources
}
const heading = /^(个人简介|个人优势|职业概述|求职意向|工作经历|实习经历|项目经历|个人项目|教育与研究|技能与语言|教育经历|教育背景|专业技能|技能清单|荣誉奖项|证书|自我评价|summary|profile|experience|work experience|projects|personal projects|education|skills|languages|certifications)[:：]?$/i

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch(`${API_BASE}/api/resumes${path}`, { cache: 'no-store', ...options })
  if (!response.ok) {
    const error = await response.json().catch(() => ({}))
    throw new Error(error.message || `请求失败（${response.status}），请重试`)
  }
  return response.json()
}
function json(method: string, value: unknown): RequestInit {
  return { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(value) }
}
function saveDocumentLayout(id: string, next: ResumeLayout) {
  return request<ResumeLayout>(`/documents/${id}/layout`, json('PUT', next))
}

async function applyDocumentTemplate(id: string, template: string, layout?: ResumeLayout) {
  const current = layout ?? await request<ResumeLayout>(`/documents/${id}/layout`)
  return current.template === template ? current : saveDocumentLayout(id, { ...current, template })
}

function restoreDraftLayout(draft: Draft): ResumeLayout | null {
  if (typeof draft.template !== 'string' || !/^[a-z0-9-]{1,40}$/.test(draft.template)) return null
  const saved = draft.layout
  if (saved?.template === draft.template && saved.fontSize >= 10 && saved.fontSize <= 12 && saved.lineHeight >= 1.4 && saved.lineHeight <= 1.9
    && typeof saved.fontSize === 'number' && typeof saved.lineHeight === 'number') return saved
  return { ...DEFAULT_LAYOUT, template: draft.template }
}
function date(value: string) { return new Date(value).toLocaleString('zh-CN', { hour12: false }) }
function errorText(error: unknown) {
  return error instanceof Error ? error.name === 'TimeoutError' ? '诊断等待超时，请稍后从历史诊断中查看结果，或重试' : error.message : '操作失败，请重试'
}

function ResumeText({ content }: { content: string }) {
  const lines = content.split(/\r\n|\r|\n/)
  const first = lines.findIndex(line => Boolean(line.trim()))
  const inline = (text: string) => text.split(/(\*\*[^*]+\*\*)/).map((part,index) => part.startsWith('**') ? <strong key={index}>{part.slice(2,-2)}</strong> : part)
  return <>{lines.map((line,index) => {
    const clean = line.replace(/^#{1,4}\s+/, '').trim()
    if (index === first) return <h2 key={index}>{inline(clean)}</h2>
    if (heading.test(clean)) return <h3 key={index}>{inline(clean)}</h3>
    if (/^#{2,4}\s/.test(line)) return <h4 key={index}>{inline(clean)}</h4>
    return <p key={index}>{inline(line || '\u00a0')}</p>
  })}</>
}

export default function ResumePage() {
  return <Suspense fallback={<p role="status">正在载入简历工作台…</p>}><ResumeWorkspace /></Suspense>
}

function ResumeWorkspace() {
  const router = useRouter()
  const searchParams = useSearchParams()
  const view = new URLSearchParams(searchParams)
  const showTemplates = view.get('view') === 'templates'
  if (showTemplates) view.delete('view')
  const routeSelection = view.toString()
  const resumeHref = routeSelection ? `/resume?${routeSelection}` : '/resume'
  view.set('view', 'templates')
  const templateHref = `/resume?${view.toString()}`
  const appliedRoute = useRef<string | null>(null)
  const [documents, setDocuments] = useState<ResumeDocument[]>([])
  const [reviews, setReviews] = useState<ReviewSummary[]>([])
  const [selectedId, setSelectedId] = useState('')
  const [title, setTitle] = useState('我的简历')
  const [content, setContent] = useState('')
  const [revision, setRevision] = useState(0)
  const [jobTitle, setJobTitle] = useState('')
  const [jobDescription, setJobDescription] = useState('')
  const [review, setReview] = useState<Review | null>(null)
  const [versionTitle, setVersionTitle] = useState('')
  const [previewVersion, setPreviewVersion] = useState<ResumeDocument | null>(null)
  const [area, setArea] = useState<'materials' | 'workflow' | 'library' | 'reference' | 'research' | 'experience'>('workflow')
  const [researchHandoff, setResearchHandoff] = useState<ResearchHandoff | null>(null)
  const [researchVisited, setResearchVisited] = useState(false)
  const [step, setStep] = useState(1)
  const [panel, setPanel] = useState<string | null>(null)
  const [referenceVisited, setReferenceVisited] = useState(false)
  const [targetText, setTargetText] = useState('')
  const [market, setMarket] = useState('中国大陆')
  const [caseRefs, setCaseRefs] = useState('')
  const resolvedRole = useRef<{ key: string; jd: string; role: string } | null>(null)
  const [inputKind, setInputKind] = useState<'resume' | 'notes'>('notes')
  const [generated, setGenerated] = useState<GeneratedResume | null>(null)
  const [legacyDraft, setLegacyDraft] = useState<LegacyDraft | null>(null)
  const [textEntry, setTextEntry] = useState(false)
  const [renaming, setRenaming] = useState(false)
  const [draftStored, setDraftStored] = useState(false)
  const [mobileView, setMobileView] = useState<'edit' | 'preview'>('edit')
  const [showProcessed, setShowProcessed] = useState(false)
  const [incomingPdf, setIncomingPdf] = useState<File | null>(null)
  const [artifact, setArtifact] = useState<ResumeArtifact | null>(null)
  const previewSequence = useRef(0)
  const previewRequest = useRef<Promise<Response> | null>(null)
  const lastPreviewAttempt = useRef('')
  const lastDraftPreviewLayout = useRef('')
  const latestDraftPreviewKey = useRef('')
  const [layout, setLayout] = useState<ResumeLayout>(DEFAULT_LAYOUT)
  const [draftLayout, setDraftLayout] = useState<ResumeLayout | null>(null)
  const [draftPreviewFailure, setDraftPreviewFailure] = useState<{ key: string; message: string } | null>(null)
  const [loaded, setLoaded] = useState(false)
  const [loadError, setLoadError] = useState('')
  const [loadAttempt, setLoadAttempt] = useState(0)
  const [busy, setBusy] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  const [draftWarning, setDraftWarning] = useState('')
  const [factConfirmations, setFactConfirmations] = useState<Record<string, boolean>>({})
  const [pdfPreview, setPdfPreview] = useState<PdfPreview | null>(null)
  const [importWarnings, setImportWarnings] = useState<string[]>([])
  const upload = useRef<HTMLInputElement>(null)
  const selected = documents.find(document => document.id === selectedId)
  const dirty = selected ? selected.title !== title || selected.content !== content : Boolean(content || title !== '我的简历')
  const masters = documents.filter(document => document.kind === 'MASTER')
  const versions = documents.filter(document => document.kind === 'VERSION')
  const archivedVersion = review ? versions.find(document => document.reviewId === review.id) : undefined
  const activeSuggestions = review?.analysis.suggestions.filter(s => review.activeSuggestions.includes(s.id)) ?? []
  const pending = activeSuggestions.filter(s => s.decision === 'PENDING' || s.decision === 'ACCEPTED'
    && !s.factsConfirmed && Boolean(review?.factWarnings?.[s.id]?.length)).length
  const exportDocument = previewVersion || undefined
  const draftTemplate = draftLayout?.template
  const preparing = step <= 2 || area === 'materials'
  const viewing = step === 5
  const generatedContent = !preparing && !viewing && generated ? generated.markdown.split(/^##\s*核验底稿\s*$/m)[0].trim() : ''
  const previewContent = viewing && previewVersion ? previewVersion.content : !preparing && generated ? generatedContent : !preparing && review ? review.content : content
  const previewTitle = viewing && previewVersion ? previewVersion.title : !preparing && review ? review.jobTitle : title
  const previewLayout = viewing ? layout : draftLayout ?? DEFAULT_LAYOUT
  const layoutKey = JSON.stringify(previewLayout)
  const sameDraftLayout = Boolean(draftLayout && pdfPreview?.draftLayout === draftLayout)
  const pdfCurrent = (viewing || sameDraftLayout) && pdfPreview?.content === previewContent && pdfPreview?.title === previewTitle && pdfPreview?.layout === layoutKey
  const showDraftPdf = !viewing && Boolean(draftLayout && previewContent.trim())
  const shownPdf = (viewing ? pdfCurrent : sameDraftLayout && (showDraftPdf || textEntry)) ? pdfPreview : null
  const updatingDraftPdf = !viewing && !pdfCurrent
  const draftPreviewKey = showDraftPdf ? JSON.stringify([previewTitle, previewContent, layoutKey]) : ''
  const draftPreviewError = draftPreviewFailure?.key === draftPreviewKey ? draftPreviewFailure.message : ''
  useEffect(() => {
    const url = new URL(window.location.href)
    if (url.searchParams.get('area') !== 'research') return
    const incoming = new URLSearchParams(url.hash.slice(1))
    if (incoming.has('case')) {
      url.hash = ''
      window.history.replaceState(window.history.state, '', url)
      const markdown = incoming.get('case') ?? ''
      const jobDescription = incoming.get('jd') ?? ''
      try {
        if (markdown.length > 50_000 || jobDescription.length > 12_000) throw new Error()
        const envelope = JSON.parse(markdown)
        if (typeof envelope?.payload !== 'string' || !envelope.payload
          || typeof envelope?.signature !== 'string' || !/^[a-f0-9]{64}$/i.test(envelope.signature)) throw new Error()
        setResearchHandoff({ markdown, jobDescription, autoGenerate: true })
      } catch {
        setNotice({ kind: 'error', text: '未能带入研究案例，请从研究面板重新打开。' })
      }
    } else if (url.searchParams.has('handoff')) {
      try {
        const stored = sessionStorage.getItem('getjobs-research-handoff')
        sessionStorage.removeItem('getjobs-research-handoff')
        const handoff = stored ? JSON.parse(stored) : null
        if (typeof handoff?.markdown === 'string' && handoff.markdown.length <= 150_000
          && typeof handoff.jobDescription === 'string' && handoff.jobDescription.length <= 12_000) {
          setResearchHandoff(handoff)
        }
      } catch {
        setNotice({ kind: 'error', text: '未能带入研究案例，请重试或导入已下载的文件。' })
      }
      url.searchParams.delete('handoff')
      window.history.replaceState(window.history.state, '', url)
    }
    setResearchVisited(true)
    setArea('research')
  }, [])

  useEffect(() => { if (notice?.kind !== 'success') return; const timer = setTimeout(() => setNotice(null),4000); return () => clearTimeout(timer) },[notice])

  function goStep(next: number) { setArea('workflow'); setStep(next); setMobileView(next === 5 ? 'preview' : 'edit'); setNotice(null) }
  async function openDelivery(document?: ResumeDocument, savedLayout?: ResumeLayout) {
    previewSequence.current++
    lastPreviewAttempt.current = ''
    setArtifact(null); setPreviewVersion(document || null); setLayout(savedLayout ?? DEFAULT_LAYOUT)
    if (document && review?.id !== document.reviewId) setReview(null)
    if (document) setGenerated(current => current && current.markdown.split(/^##\s*核验底稿\s*$/m)[0].trim() === document.content.trim() ? current : null)
    setPdfPreview(null); goStep(5)
    if (document && !savedLayout) {
      setBusy('layout')
      try { setLayout(await request<ResumeLayout>(`/documents/${document.id}/layout`)) }
      catch (error) { setNotice({ kind: 'error', text: `无法载入排版设置：${errorText(error)}。当前使用默认排版。` }) }
      finally { setBusy('') }
    }
  }
  async function openEditedDelivery(document: ResumeDocument) {
    const savedLayout = draftTemplate ? await applyDocumentTemplate(document.id, draftTemplate) : undefined
    await openDelivery(document, savedLayout)
  }
  function previewMatchesDraft() {
    return Boolean(previewVersion && (previewVersion.id === selectedId || review || generated))
  }
  async function changeLayout(next: ResumeLayout) {
    if (!previewVersion) return
    setArtifact(null); setBusy('layout'); setNotice(null)
    try {
      const saved = await saveDocumentLayout(previewVersion.id, next)
      setLayout(saved)
      if ((draftLayout || saved.template !== layout.template) && previewMatchesDraft()) setDraftLayout(saved)
    }
    catch (error) { setNotice({ kind: 'error', text: `排版设置未保存：${errorText(error)}` }) }
    finally { setBusy('') }
  }
  async function composeResearch(selection: ResearchResumeSelection) {
    const document = await request<ResumeDocument>('/research-draft/resume', json('POST', selection))
    const source = documents.find(item => item.id === selection.sourceId)
    if (source) carryTimeline(workTimelineSources(source.title, source.content), source.id, workTimelineSources(document.title, document.content), document.id)
    remember(document)
    setPanel(null)
    await openDelivery(document)
  }
  function changeJob(name: string, description: string) {
    setJobTitle(name); setJobDescription(description); setTargetText(description || name); setArtifact(null); setReview(null); setPreviewVersion(null); setPdfPreview(null)
  }

  useEffect(() => {
    const controller = new AbortController()
    request<Workspace>('', { signal: controller.signal }).then(async workspace => {
      setDocuments(workspace.documents)
      setReviews(workspace.reviews)
      let draft: Draft | undefined
      try {
        const legacy = (() => { try { return JSON.parse(localStorage.getItem('getjobs.experience.workbench.v1') || 'null') } catch { return null } })()
        if (legacy && typeof legacy.experience === 'string' && legacy.experience.trim() && typeof legacy.role === 'string' && typeof legacy.jd === 'string') setLegacyDraft(legacy)
        const parsed = JSON.parse(localStorage.getItem(DRAFT_KEY) || 'null')
        if (parsed && typeof parsed.documentId === 'string' && typeof parsed.title === 'string' && typeof parsed.content === 'string'
          && Number.isInteger(parsed.revision) && typeof parsed.jobTitle === 'string' && typeof parsed.jobDescription === 'string') draft = parsed
      } catch { /* An unreadable browser draft does not hide the saved server documents. */ }
      const saved = draft?.documentId ? workspace.documents.find(document => document.id === draft?.documentId && document.kind === 'MASTER') : undefined
      if (draft && (!draft.documentId || saved)) {
        setSelectedId(draft.documentId); setTitle(draft.title); setContent(draft.content); setRevision(saved && saved.content === draft.content && saved.title === draft.title ? saved.revision : draft.revision)
        setDraftLayout(restoreDraftLayout(draft))
        setJobTitle(draft.jobTitle); setJobDescription(draft.jobDescription); setTargetText(draft.targetText ?? (draft.jobDescription || draft.jobTitle)); setMarket(draft.market || '中国大陆'); setCaseRefs(typeof draft.caseRefs === 'string' ? draft.caseRefs : ''); setInputKind(draft.inputKind === 'notes' ? 'notes' : 'resume')
        if (draft.generated && typeof draft.generated.markdown === 'string' && typeof draft.generated.context === 'string') { const previous = JSON.stringify([draft.content,draft.targetText ?? (draft.jobDescription || draft.jobTitle),draft.inputKind || 'resume',draft.market || '中国大陆']); setGenerated(!draft.caseRefs && draft.generated.context === previous ? { ...draft.generated, context: JSON.stringify([...JSON.parse(previous),'']) } : draft.generated); setStep(4) }
        if (draft.reviewId && !new URLSearchParams(window.location.search).toString()) { try { const restored = await request<Review>('/reviews/' + draft.reviewId, { signal: controller.signal }); if (!controller.signal.aborted) { setReview(restored); setVersionTitle((draft.title + ' · ' + restored.jobTitle).slice(0,120)); setStep(restored.analysis.plan && !restored.analysis.plan.selection ? 3 : 4) } } catch { /* The source and server history remain available. */ } }
        if (saved && saved.revision !== draft.revision && (saved.content !== draft.content || saved.title !== draft.title)) setDraftWarning('本地草稿对应的母版已更新。请另存为新母版，或点击“重新载入”读取已保存内容。')
      }
      setLoaded(true); setLoadError('')
    }).catch(error => { if (!controller.signal.aborted) setLoadError(errorText(error)) })
    return () => controller.abort()
  }, [loadAttempt])

  useEffect(() => {
    if (!loaded || appliedRoute.current === routeSelection) return
    appliedRoute.current = routeSelection
    const parameters = new URLSearchParams(routeSelection)
    const next = parameters.get('area')
    if (next === 'library') { router.replace('/'); return }
    if (parameters.get('new') === '1') { setSelectedId(''); setTitle('我的简历'); setContent(''); setCaseRefs(''); setRevision(0); setJobTitle(''); setJobDescription(''); setTargetText(''); setReview(null); setGenerated(null); setArtifact(null); setDraftLayout(null); setInputKind('notes'); setStep(1); setArea('workflow'); router.replace('/resume') }
    const sourceId = parameters.get('source')
    if (sourceId) { choose(sourceId); setInputKind('resume'); setArea('workflow') }
    const artifactId = parameters.get('artifact')
    if (artifactId) { setArea('workflow'); setStep(5); setPreviewVersion(null); void request<ResumeArtifact>('/artifacts/' + encodeURIComponent(artifactId)).then(setArtifact).catch(error => setNotice({ kind: 'error', text: errorText(error) })) }
    if (next && ['materials','workflow','library','reference','research','experience'].includes(next)) {
      setArea(next as typeof area)
      if (next === 'research') setResearchVisited(true)
      if (next === 'experience') { setInputKind('notes'); setArea('workflow'); setStep(1) }
      if (next === 'reference') setReferenceVisited(true)
    }
    const documentId = parameters.get('document')
    if (documentId) {
      const document = documents.find(item => item.id === documentId)
      if (document) void openDelivery(document)
      else { setArea('library'); setNotice({ kind: 'error', text: '这份简历已无法读取，请从我的简历重新选择。' }) }
    } else if (parameters.get('delivery') === 'file') { router.replace('/applications?prepare=1'); return }
    const reviewId = parameters.get('review')
    if (reviewId) {
      const entry = reviews.find(item => item.id === reviewId)
      if (entry) void openReview(entry)
    }
    if (parameters.get('job') === 'selected') {
      try {
        const stored = JSON.parse(sessionStorage.getItem('getjobs.selected-job.v1') || 'null')
        if (stored && typeof stored.title === 'string' && typeof stored.description === 'string') {
          changeJob(stored.title.slice(0,120), stored.description.slice(0,20000))
          setArea('workflow'); setStep(content.trim() ? 2 : 1)
          setNotice({ kind: 'success', text: '已带入所选岗位要求，请核对资料后开始诊断。' })
        }
      } catch { setNotice({ kind: 'error', text: '岗位交接未能读取，请重新选择岗位。' }) }
    }
  // Route entry is applied once after the saved workspace loads, preserving in-page edits.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [loaded, routeSelection])

  useEffect(() => {
    if (!loaded) return
    try { localStorage.setItem(DRAFT_KEY, JSON.stringify({ documentId: selectedId, title, content, revision, jobTitle, jobDescription, targetText, market, caseRefs, inputKind, generated, step, reviewId: review?.id, template: draftTemplate, layout: draftLayout ?? undefined })); setDraftStored(true) }
    catch { setDraftStored(false); setDraftWarning('本地暂存失败，请从“文档操作”保存当前资料。') }
  }, [loaded, selectedId, title, content, revision, jobTitle, jobDescription, targetText, market, caseRefs, inputKind, generated, step, review?.id, draftTemplate, draftLayout])

  useEffect(() => {
    if (!dirty) return
    const protect = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = '' }
    window.addEventListener('beforeunload', protect)
    return () => window.removeEventListener('beforeunload', protect)
  }, [dirty])

  function remember(document: ResumeDocument) {
    setDocuments(current => [document, ...current.filter(item => item.id !== document.id)])
  }
  function canSwitch() { return !dirty || window.confirm('当前输入尚未保存。切换后将载入另一份内容，是否继续？') }
  function choose(id: string) {
    if (!canSwitch()) return
    const document = documents.find(item => item.id === id)
    setDraftLayout(null)
    setSelectedId(document?.id || ''); setTitle(document?.title || '我的简历'); setContent(document?.content || '')
    setRevision(document?.revision || 0); setReview(null); setGenerated(null); setArtifact(null); setInputKind('resume'); setPreviewVersion(null); setStep(1); setNotice(null); setDraftWarning(''); setImportWarnings([])
  }
  async function persist(asNew = false) {
    const editing = Boolean(selected && selected.kind === 'MASTER' && !asNew)
    const document = await request<ResumeDocument>(editing ? `/documents/${selectedId}` : '/documents', json(editing ? 'PUT' : 'POST', { title, content, revision }))
    carryTimeline(workTimelineSources(title, content, generated), selectedId || 'draft', workTimelineSources(document.title, document.content, generated), document.id)
    remember(document); setSelectedId(document.id); setRevision(document.revision); setDraftWarning('')
    if (!review || review.documentId !== document.id || review.documentRevision !== document.revision) setReview(null)
    if (draftTemplate) await applyDocumentTemplate(document.id, draftTemplate)
    return document
  }
  async function save(asNew = false) {
    setBusy('save'); setNotice(null)
    try { await persist(asNew); setNotice({ kind: 'success', text: '母版已保存到本机。' }) }
    catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function importFile(file: File) {
    if (file.size > 5 * 1024 * 1024) { setNotice({ kind: 'error', text: '请选择 5 MB 以内的文件。' }); return false }
    if (content && !window.confirm('导入将替换编辑区中的文字；已保存的母版保留。是否继续？')) return
    setBusy('import'); setNotice(null)
    try {
      const form = new FormData(); form.append('file', file, file.name.replace(/\.markdown$/i, '.md'))
      const result = await request<{ content: string; warnings: string[] }>('/import', { method: 'POST', body: form })
      if (content || selectedId) setDraftLayout(null)
      setContent(result.content); setReview(null); setGenerated(null); setArtifact(null); setPreviewVersion(null); setPdfPreview(null); setInputKind('resume'); setArea('workflow'); setStep(1)
      setImportWarnings(result.warnings || [])
      setSelectedId(''); setRevision(0); setTitle(file.name.replace(/\.[^.]+$/, '').slice(0, 120))
      setTextEntry(false); setNotice({ kind: 'success', text: '文字已提取，请核对姓名、时间与段落顺序。' }); return true
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }); return false }
    finally { setBusy(''); if (upload.current) upload.current.value = '' }
  }
  async function confirmProjectPlan(choices: ProjectChoice[], educationFirst: boolean) {
    if (!review) return
    setBusy('plan'); setNotice(null)
    try {
      setReview(await request<Review>(`/reviews/${review.id}/project-plan`, json('POST', { revision: review.revision, choices, educationFirst })))
      goStep(4)
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function decide(suggestion: Suggestion, decision: Decision) {
    if (!review) return
    setBusy(`decision-${suggestion.id}`); setNotice(null)
    try {
      setReview(await request<Review>(`/reviews/${review.id}/suggestions/${suggestion.id}`, json('POST', {
        decision, revision: review.revision, factsConfirmed: suggestion.factsConfirmed || Boolean(factConfirmations[`${review.id}:${suggestion.id}`]),
      })))
      if (decision === 'PENDING') setFactConfirmations(current => ({ ...current, [`${review.id}:${suggestion.id}`]: false }))
    }
    catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function saveVersion() {
    if (!review) return
    setBusy('version'); setNotice(null)
    try {
      const document = await request<ResumeDocument>(`/reviews/${review.id}/version`, json('POST', { title: versionTitle, revision: review.revision }))
      remember(document); await openEditedDelivery(document)
      setNotice({ kind: 'success', text: '岗位版本已保存，可以导出 PDF；母版保持原样。' })
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function openReview(summary: ReviewSummary) {
    if (!canSwitch()) return
    setBusy('review'); setNotice(null)
    try {
      const result = await request<Review>(`/reviews/${summary.id}`)
      setPreviewVersion(null)
      const document = documents.find(item => item.id === result.documentId)
      if (result.documentId !== selectedId) setDraftLayout(null)
      setSelectedId(document?.id || ''); setTitle(document?.title || '我的简历'); setContent(document?.content || '')
      setRevision(document?.revision || 0); setReview(result); setJobTitle(result.jobTitle); setJobDescription(result.jobDescription)
      setVersionTitle(`${document?.title || '简历'} · ${result.jobTitle}`.slice(0, 120)); setArea('workflow')
      setStep(result.analysis.plan && !result.analysis.plan.selection ? 3 : 4); setDraftWarning(''); setImportWarnings([])
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function editOriginalPdf() {
    if ((!exportDocument && !artifact) || busy) return
    setBusy('pdf-edit'); setNotice(null)
    try {
      const response = await fetch(artifact ? `${API_BASE}/api/resumes/artifacts/${artifact.id}/pdf` : `${API_BASE}/api/resumes/documents/${exportDocument!.id}/pdf?${new URLSearchParams({ template: layout.template, fontSize: String(layout.fontSize), lineHeight: String(layout.lineHeight) })}`, { cache: 'no-store' })
      if (!response.ok) throw new Error('无法生成编辑原稿，请重试。')
      const bytes = new Uint8Array(await response.arrayBuffer())
      const { pdfDraft } = await import('@/lib/pdf-editor')
      await pdfDraft({ name: `${(artifact?.title || exportDocument!.title).replace(/\.pdf$/i,'')}.pdf`, original: bytes, edited: bytes, updatedAt: Date.now(), page: 0 })
      router.push('/resume/editor?open=prepared')
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function extractUploadedPdf() {
    if (!artifact || busy) return
    setBusy('import'); setNotice(null)
    try {
      const response = await fetch(`${API_BASE}/api/resumes/artifacts/${artifact.id}/pdf`, { cache: 'no-store' })
      if (!response.ok) throw new Error('原稿读取失败，请重试。')
      const file = new File([await response.blob()], artifact.title.replace(/\.pdf$/i, '') + '.pdf', { type: 'application/pdf' })
      if (await importFile(file)) router.replace('/resume')
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function previewPdf() {
    const token = ++previewSequence.current
    let operation: Promise<Response> | undefined
    if (viewing) { setBusy('preview'); setNotice(null) }
    else setDraftPreviewFailure(null)
    try {
      if (previewRequest.current) await previewRequest.current.catch(() => {})
      if (token !== previewSequence.current) return
      const options = { ...json('POST', { title: previewTitle, content: previewContent, layout: previewLayout }), signal: AbortSignal.timeout(60_000) }
      const render = () => fetch(`${API_BASE}/api/resumes/preview`, options)
      operation = (async () => {
        let response = await render()
        for (let retry = 0; response.status === 429 && retry < 20 && token === previewSequence.current; retry++) {
          await response.body?.cancel()
          await new Promise(resolve => setTimeout(resolve, 1500))
          if (token !== previewSequence.current) return response
          response = await render()
        }
        return response
      })()
      previewRequest.current = operation
      const response = await operation
      if (token !== previewSequence.current) return
      if (!response.ok) {
        const error = await response.json().catch(() => ({})); throw new Error(error.message || '无法生成 PDF 预览，请重试')
      }
      const result: { totalPages: number; images: string[]; truncated: boolean } = await response.json()
      if (token !== previewSequence.current) return
      if (!viewing) {
        if (latestDraftPreviewKey.current !== draftPreviewKey) return
        if (!result.images.length) throw new Error('无法加载版式预览，请重试')
        await Promise.all(result.images.map(src => {
          const image = new window.Image()
          image.src = src
          return image.decode()
        })).catch(() => { throw new Error('无法加载版式预览，请重试') })
        if (token !== previewSequence.current || latestDraftPreviewKey.current !== draftPreviewKey) return
      }
      setPdfPreview({ layout: layoutKey, draftLayout: viewing ? null : draftLayout, title: previewTitle, content: previewContent, pages: result.totalPages, images: result.images, truncated: result.truncated })
    } catch (error) {
      if (token === previewSequence.current) {
        if (viewing) setNotice({ kind: 'error', text: errorText(error) })
        else setDraftPreviewFailure({ key: draftPreviewKey, message: errorText(error) })
      }
    }
    finally {
      if (operation && previewRequest.current === operation) previewRequest.current = null
      if (viewing && token === previewSequence.current) setBusy('')
    }
  }

  async function receiveFile(file: File) {
    if (file.size > (/\.pdf$/i.test(file.name) ? 25 : 5) * 1024 * 1024) { setNotice({ kind: 'error', text: '内容导入支持 5 MB，原稿 PDF 编辑支持 25 MB。' }); return }
    if (/\.pdf$/i.test(file.name)) { setIncomingPdf(file); return }
    await importFile(file)
  }
  function exportText(kind: 'source' | 'body' | 'evidence') {
    const text = kind === 'source' ? content : generated?.markdown || review?.content || previewVersion?.content || content
    const value = kind === 'body' ? text.split(/^##\s*核验底稿\s*$/m)[0].trim() : text
    const url = URL.createObjectURL(new Blob([value], { type: 'text/plain;charset=utf-8' })), link = document.createElement('a')
    link.href = url; link.download = `${title.replace(/[\\/:*?"<>|]/g,'_')}${kind === 'evidence' ? '-含核验底稿' : ''}.${kind === 'source' ? 'txt' : 'md'}`
    link.click(); setTimeout(() => URL.revokeObjectURL(url),10000)
  }
  async function loadGeneratedFile(file: File) {
    if (!generated) return
    if (file.size > 150000) { setNotice({ kind: 'error', text: '请选择 150 KB 以内的 Markdown。' }); return }
    try { setGenerated({ ...generated, markdown: await file.text() }); setPanel(null); goStep(4) }
    catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
  }
  function restoreLegacyDraft() {
    if (!legacyDraft || !canSwitch()) return
    const target = legacyDraft.mode === 'jd' ? legacyDraft.jd : legacyDraft.role
    const expected = JSON.stringify([legacyDraft.mode,legacyDraft.role,legacyDraft.market || '',legacyDraft.jd,legacyDraft.experience,legacyDraft.cases || ''])
    const result = legacyDraft.result && typeof legacyDraft.result.markdown === 'string' ? { markdown: legacyDraft.result.markdown, context: legacyDraft.result.context === expected ? JSON.stringify([legacyDraft.experience,target,'notes',legacyDraft.market || '中国大陆',legacyDraft.cases || '']) : 'stale-import' } : null
    setDraftLayout(null)
    setSelectedId(''); setTitle(legacyDraft.result?.title || '恢复的经历草稿'); setRevision(0); setContent(legacyDraft.experience)
    setTargetText(target); setMarket(legacyDraft.market || '中国大陆'); setCaseRefs(legacyDraft.cases || ''); setJobTitle(legacyDraft.role); setJobDescription(legacyDraft.mode === 'jd' ? legacyDraft.jd : '')
    setInputKind('notes'); setGenerated(result); setReview(null); setArtifact(null); setPreviewVersion(null); setStep(result ? 4 : 1); setArea('workflow'); setPanel(null)
    setNotice({ kind: 'success', text: '原经历生成草稿已恢复，旧记录仍保留。请核对材料与目标后继续。' })
  }
  async function openIncomingPdf() {
    if (!incomingPdf) return
    setBusy('pdf-edit')
    try {
      const bytes = new Uint8Array(await incomingPdf.arrayBuffer())
      const { pdfDraft } = await import('@/lib/pdf-editor')
      await pdfDraft({ name: incomingPdf.name, original: bytes, edited: bytes, updatedAt: Date.now(), page: 0 })
      router.push('/resume/editor?open=prepared')
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function prepareResume() {
    if (!content.trim() || !title.trim() || !targetText.trim()) { setNotice({ kind: 'error', text: '请提供经历材料和目标岗位；只改原稿无需填写 JD。' }); return }
    if (/^https?:\/\/\S+$/i.test(targetText.trim())) { setNotice({ kind: 'error', text: '当前无法直接读取岗位链接，请粘贴完整 JD，或只填写岗位名称。' }); return }
    setBusy('prepare'); setNotice(null); setArtifact(null)
    try {
      let jd = targetText.trim()
      let role = jobTitle || jd.split('\n')[0].slice(0,120)
      const targetKey = JSON.stringify([targetText.trim(),market.trim()])
      if (resolvedRole.current?.key === targetKey) { jd = resolvedRole.current.jd; role = resolvedRole.current.role }
      if (!jd.includes('\n') && jd.length <= 120 && targetText.trim() !== jobDescription.trim()) {
        setBusy('profile')
        const profile = await request<{ role: string; jobs: { company: string; title: string; requirements: string[]; url: string }[]; abilities: { name: string; description: string }[] }>('/experience/role-profile', { ...json('POST', { role: jd, market, seniority: '' }), signal: AbortSignal.timeout(620000) })
        if (!profile.jobs.length) throw new Error('未找到有效岗位样本。请提供地区或完整 JD；现有材料已保留。')
        role = profile.role
        jd = [`目标岗位：${profile.role}`, ...profile.abilities.map(item => `${item.name}：${item.description}`), ...profile.jobs.map(item => `${item.company}｜${item.title}｜${item.requirements.join('；')}｜${item.url}`)].join('\n')
        resolvedRole.current = { key: targetKey, jd, role }
      }
      setJobTitle(role); setJobDescription(jd)
      const document = !selected || dirty ? await persist() : selected
      if (inputKind === 'notes') {
        setBusy('generate')
        const response = await fetch(`${API_BASE}/api/resumes/experience/draft`, { ...json('POST', { jd, experience: content, cases: caseRefs }), signal: AbortSignal.timeout(200000) })
        if (!response.ok) { const error = await response.json().catch(() => null); throw new Error(error?.message || '整理失败，请重试。') }
        const markdown = await response.text()
        if (!markdown.trim()) throw new Error('未生成有效内容。请补充材料后重试。')
        setGenerated({ markdown, context: JSON.stringify([content,targetText,inputKind,market,caseRefs]) }); setReview(null); setArea('workflow'); setStep(4)
        setNotice({ kind: 'success', text: '已整理经历，请核对项目、贡献与指标依据。' })
      } else {
        setBusy('analyze')
        let result = await request<Review>('/reviews', { ...json('POST', { documentId: document.id, revision: document.revision, jobTitle: role, jobDescription: jd, planning: true }), signal: AbortSignal.timeout(100000) })
        if (result.analysis.plan && !result.analysis.plan.selection) {
          const plan = result.analysis.plan
          const lines = result.sourceContent.split(/\r\n|\r|\n/)
          const ranked = [...new Set(plan.requirements.flatMap(item => item.evidenceLines))]
          const score = (line: number) => { const index = ranked.indexOf(line); return index < 0 ? Number.MAX_SAFE_INTEGER : index }
          const choices = result.projects.slice().sort((a,b) => Math.min(...a.bullets.map(score)) - Math.min(...b.bullets.map(score))).map(project => ({ line: project.line, points: project.bullets.map(line => {
            const existing = lines[line - 1]?.replace(/^\s*[-•·*]\s*/, '').match(/^(?:\*\*)?([\u4e00-\u9fff]{4})(?:\*\*)?[：:]/)?.[1]
            return { line, label: existing || plan.labels[line] || '' }
          }) }))
          const valid = choices.every(project => project.points.length >= 3 && project.points.length <= 4
            && project.points.every(point => /^\p{Script=Han}{4}$/u.test(point.label))
            && new Set(project.points.map(point => point.label)).size === project.points.length)
          // Keep an incomplete review available for correction instead of discarding the AI result.
          if (!choices.length || valid) result = await request<Review>(`/reviews/${result.id}/project-plan`, json('POST', { revision: result.revision, choices, educationFirst: result.educationCanMove }))
        }
        setGenerated(null); setReview(result); setReviews(current => [result,...current.filter(item => item.id !== result.id)])
        setVersionTitle(`${document.title} · ${role}`.slice(0,120)); setArea('workflow'); setStep(4)
        setNotice({ kind: 'success', text: '修改建议已就绪。' })
      }
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function saveGenerated() {
    if (!generated || generated.context !== JSON.stringify([content,targetText,inputKind,market,caseRefs])) { setNotice({ kind: 'error', text: '材料或目标已变化，请重新整理。' }); return }
    setBusy('save')
    try {
      const validated = await request<{ content: string }>('/experience/validate', json('POST', { title, markdown: generated.markdown, experience: content }))
      const document = await request<ResumeDocument>('/documents', json('POST', { title: `${title} · ${jobTitle || '岗位版'}`.slice(0,120), content: validated.content, revision: 0 }))
      remember(document)
      try { await openEditedDelivery(document) }
      catch (error) { await openDelivery(document); setNotice({ kind: 'error', text: `模板未保存，请重新应用。${errorText(error)}` }) }
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function ensureArtifact() {
    if (artifact) return artifact
    if (!previewVersion || !pdfCurrent) throw new Error('请先完成当前 PDF 预览。')
    const file = await request<ResumeArtifact>(`/documents/${previewVersion.id}/artifact`, json('POST', { revision: previewVersion.revision, layout }))
    setArtifact(file)
    return file
  }
  async function finishPdf(deliver = false) {
    setBusy('confirm'); setNotice(null)
    try {
      const file = await ensureArtifact()
      if (deliver) sendArtifactToJobs(file)
      else await downloadArtifact(file)
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  async function downloadArtifact(file: ResumeArtifact) {
    setBusy('pdf')
    try {
      const response = await fetch(`${API_BASE}/api/resumes/artifacts/${file.id}/pdf`, { cache: 'no-store' })
      if (!response.ok) throw new Error('成品下载失败，请重试。')
      const url = URL.createObjectURL(await response.blob()), link = document.createElement('a')
      link.href = url; link.download = file.title.replace(/\.pdf$/i,'') + '.pdf'; link.click(); setTimeout(() => URL.revokeObjectURL(url),10000)
    } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
    finally { setBusy('') }
  }
  function sendArtifactToJobs(file: ResumeArtifact) {
    try { sessionStorage.setItem('getjobs.delivery.artifact.v1',file.id); router.push('/applications?prepare=1') }
    catch { setNotice({ kind: 'error', text: '无法暂存成品选择，请在投递准备中重新选择。' }) }
  }
  useEffect(() => {
    if (step !== 5 || !previewVersion || artifact || showTemplates || busy || pdfCurrent) return
    const key = JSON.stringify([previewVersion.id, previewVersion.revision, layoutKey])
    if (lastPreviewAttempt.current === key) return
    const timer = setTimeout(() => { lastPreviewAttempt.current = key; void previewPdf() },250)
    return () => clearTimeout(timer)
  // Render only the current document/layout snapshot; updates restart this debounce.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [step, previewVersion?.id, layoutKey, artifact, showTemplates, busy, pdfCurrent])

  useEffect(() => {
    latestDraftPreviewKey.current = draftPreviewKey
    if (!loaded || !draftPreviewKey || showTemplates || busy || pdfCurrent || draftPreviewError) return
    const delay = lastDraftPreviewLayout.current === layoutKey ? 450 : 0
    const timer = setTimeout(() => { lastDraftPreviewLayout.current = layoutKey; void previewPdf() }, delay)
    return () => clearTimeout(timer)
  // Re-render the current draft snapshot in the background after template or text changes.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [loaded, draftPreviewKey, showTemplates, busy, pdfCurrent, draftPreviewError, layoutKey])

  const sourceSelector = <div className={styles.toolbar}>
    <label htmlFor="resume-selector">资料母版</label>
    <select id="resume-selector" className={styles.select} value={selectedId} disabled={Boolean(busy)} onChange={event => choose(event.target.value)}>
      <option value="">新建资料</option>{masters.map(item => <option key={item.id} value={item.id}>{item.title}</option>)}
    </select>
    <Button variant="ghost" size="sm" disabled={Boolean(busy)} onClick={() => { choose(''); setArea('materials') }}><BiPlus aria-hidden="true" />新建</Button>
    <span className={styles.saveState}>{dirty ? '有未保存的修改' : selected ? `已保存 · 修订 ${selected.revision}` : '保存在本机'}</span>
  </div>
  const suggestions = review && <>
    <div className={styles.sectionHeader}><div><h2>待确认 · {pending}</h2><HelpTip label="核对修改">接受修改后更新预览，也可保留原文或撤销。职责和指标需本人核实。</HelpTip></div><span className={styles.badge}>{activeSuggestions.length - pending} / {activeSuggestions.length}</span></div>
    {activeSuggestions.length === 0 && <div className={styles.empty}>当前内容没有待改写的要点，可以直接保存岗位版本。</div>}
    {activeSuggestions.filter(suggestion => showProcessed || suggestion.decision === 'PENDING' || suggestion.decision === 'ACCEPTED' && !suggestion.factsConfirmed && Boolean(review.factWarnings?.[suggestion.id]?.length)).map(suggestion => <article key={suggestion.id} className={styles.suggestion} data-review-pending={suggestion.decision === 'PENDING' || suggestion.decision === 'ACCEPTED' && !suggestion.factsConfirmed && Boolean(review.factWarnings?.[suggestion.id]?.length)}>
      <div className={styles.suggestionHeader}><h3>第 {suggestion.line} 行</h3><span className={styles.status}>{suggestion.decision === 'ACCEPTED' ? <><BiCheck aria-hidden="true" />已接受</> : suggestion.decision === 'REJECTED' ? '已保留原文' : '待确认'}</span></div>
      <div className={styles.comparison}><p>{suggestion.after}</p><details><summary>原文、修改理由与依据</summary><h4>原文</h4><p>{suggestion.before}</p><h4>修改理由</h4><p>{suggestion.reason}</p><h4>原文依据 · 第 {suggestion.evidenceLines.join('、')} 行</h4>{suggestion.evidenceLines.map(line => <blockquote key={line}>{review.sourceContent.split(/\r\n|\r|\n/)[line - 1]}</blockquote>)}</details></div>
      {Boolean(review.factWarnings?.[suggestion.id]?.length) && <div className={styles.factWarning}>
        <h4>需要核实的表述</h4><ul>{review.factWarnings[suggestion.id].map(item => <li key={item}>{item}</li>)}</ul>
        <HelpTip label="操作提示"><p>这些提示来自文字对照，事实真实性需由你核实。</p></HelpTip>
        <label><input type="checkbox" checked={suggestion.factsConfirmed || Boolean(factConfirmations[`${review.id}:${suggestion.id}`])}
          disabled={Boolean(busy) || Boolean(archivedVersion) || suggestion.decision === 'ACCEPTED' && suggestion.factsConfirmed}
          onChange={event => setFactConfirmations(current => ({ ...current, [`${review.id}:${suggestion.id}`]: event.target.checked }))} />我已核实上述词语与职责表述有事实依据</label>
      </div>}
      {!archivedVersion && <div className={styles.actions}>
        <Button size="sm" disabled={Boolean(busy) || suggestion.decision === 'ACCEPTED' && (suggestion.factsConfirmed || !review.factWarnings?.[suggestion.id]?.length)
          || Boolean(review.factWarnings?.[suggestion.id]?.length) && !suggestion.factsConfirmed && !factConfirmations[`${review.id}:${suggestion.id}`]} onClick={() => decide(suggestion, 'ACCEPTED')}>接受修改</Button>
        <Button size="sm" variant="outline" disabled={Boolean(busy) || suggestion.decision === 'REJECTED'} onClick={() => decide(suggestion, 'REJECTED')}>保留原文</Button>
        {suggestion.decision !== 'PENDING' && <Button size="sm" variant="ghost" disabled={Boolean(busy)} onClick={() => decide(suggestion, 'PENDING')}>撤销决定</Button>}
      </div>}
    </article>)}
    {activeSuggestions.some(suggestion => suggestion.decision !== 'PENDING') && <button className="flow-link" onClick={() => setShowProcessed(value => !value)}>{showProcessed ? '收起已处理修改' : '查看已处理修改'}</button>}
    <details className={styles.archive}><summary>版本名称</summary>
      <label className={styles.label} htmlFor="version-title">版本名称</label><Input id="version-title" value={versionTitle} maxLength={120} disabled={Boolean(busy) || Boolean(archivedVersion)} onChange={event => setVersionTitle(event.target.value)} />
    </details>
  </>

  function editMaterialContext() {
    if (step === 5 && previewVersion) {
      if (!canSwitch()) return
      setDraftLayout(layout)
      setSelectedId(''); setTitle(previewVersion.title); setContent(previewVersion.content); setRevision(0)
      if (review?.id !== previewVersion.reviewId) { setJobTitle(''); setJobDescription(''); setTargetText('') }
      setReview(null); setGenerated(null); setArtifact(null); setPreviewVersion(null); setInputKind('resume')
    }
    goStep(1)
  }
  const closePanel = () => { setPanel(null); if (area === 'reference' || area === 'research' || area === 'library') setArea('workflow') }
  const rawCurrent = Boolean(generated && generated.context === JSON.stringify([content, targetText, inputKind, market, caseRefs]))
  const workspaceStep = !loaded ? '' : artifact ? '已确认成品' : viewing ? '预览成品' : preparing ? '准备材料' : step === 3 ? '项目与排序' : '核对内容'
  useWorkspaceLocation(showTemplates ? '' : workspaceStep, showTemplates ? '简历模板库' : undefined, showTemplates ? resumeHref : undefined)
  const hasMaterial = Boolean(content.trim())
  const emptyWorkspace = preparing && !hasMaterial && !shownPdf
  const displayTitle = artifact?.title || previewVersion?.title || (hasMaterial || selected ? title : '新建简历')
  const timelineDocument = artifact ? documents.find(document => document.id === artifact.documentId) : viewing ? previewVersion : null
  const timelineText = timelineDocument?.content ?? (artifact || viewing ? '' : content)
  const timelineSources = workTimelineSources(timelineDocument?.title || title, timelineText, artifact || viewing ? null : generated)
  const canApplyTemplate = loaded && !artifact && (!viewing || Boolean(previewVersion))
  const templateSource = canApplyTemplate && previewContent.trim() ? {
    title: previewTitle, content: previewContent, layout: previewLayout,
    layoutDocumentId: !viewing && !draftLayout ? selected?.id : undefined,
  } : undefined
  async function applyCurrentTemplate(template: ResumeTemplate, trial?: TemplateTrial) {
    if (!canApplyTemplate || busy) return
    if (trial && (trial.title !== previewTitle || trial.content !== previewContent)) {
      throw new Error('简历内容已更新，请关闭并重新预览。')
    }
    const document = viewing ? previewVersion : selected
    let applied = trial?.layout ?? { ...(draftLayout ?? DEFAULT_LAYOUT), template: template.id }
    if (document) {
      setBusy('layout')
      try {
        applied = trial
          ? await saveDocumentLayout(document.id, trial.layout)
          : await applyDocumentTemplate(document.id, template.id, viewing ? layout : undefined)
        if (viewing) setLayout(applied)
      } finally { setBusy('') }
    }
    if (!viewing || previewMatchesDraft()) setDraftLayout(applied)
    if (trial && trial.layout.template === applied.template && trial.layout.fontSize === applied.fontSize
      && trial.layout.lineHeight === applied.lineHeight && trial.layout.photo === applied.photo) {
      previewSequence.current++
      setPdfPreview({
        title: trial.title, content: trial.content, layout: JSON.stringify(applied), draftLayout: viewing ? null : applied,
        pages: trial.totalPages, images: trial.images, truncated: trial.truncated,
      })
    }
    setNotice({ kind: 'success', text: `已应用「${template.name}」` })
    const active = new URLSearchParams(window.location.search)
    if (window.location.pathname.replace(/\/$/, '') === publicPath('/resume') && active.get('view') === 'templates') {
      active.delete('view')
      if (active.toString() === routeSelection) closeWorkspaceView(resumeHref)
    }
  }
  async function saveTimelineVersion(arrangedContent: string) {
    setBusy('timeline')
    try {
      const original = timelineSources[0].text
      let source = timelineDocument ?? (!dirty ? selected : undefined)
      if (!source) {
        source = documents.find(item => item.kind === 'MASTER' && item.content === original && item.title === title)
        if (!source) {
          source = await request<ResumeDocument>('/documents', json('POST', { title, content: original, revision: 0 }))
          remember(source)
        }
        carryTimeline(workTimelineSources(title, timelineText), selectedId || 'draft', workTimelineSources(source.title, source.content), source.id)
      }
      const name = source.title.endsWith(timelineVersionSuffix) ? source.title : source.title.slice(0, 120 - timelineVersionSuffix.length) + timelineVersionSuffix
      const version = await request<ResumeDocument>(`/documents/${encodeURIComponent(source.id)}/timeline-version`,
        json('POST', { title: name, content: arrangedContent, revision: source.revision }))
      remember(version)
      if (!viewing && draftTemplate) await applyDocumentTemplate(version.id, draftTemplate)
      setPanel(null)
      router.replace(`/resume?document=${encodeURIComponent(version.id)}`)
    } finally { setBusy('') }
  }
  const saveState = artifact ? '已保存成品' : !dirty && selected ? '已保存资料' : hasMaterial && draftStored ? '本地暂存' : ''
  const primaryLabel = busy ? '处理中…' : artifact || viewing ? '下载 PDF' : preparing ? inputKind === 'resume' ? '按岗位优化' : '生成简历' : generated ? '确认内容并排版' : pending ? `处理 ${pending} 项修改` : '继续预览'
  async function primaryAction() {
    if (viewing) { await finishPdf(); return }
    if (preparing) { await prepareResume(); return }
    if (generated) { await saveGenerated(); return }
    if (pending) { setShowProcessed(false); document.querySelector('[data-review-pending="true"]')?.scrollIntoView({ behavior: 'smooth', block: 'center' }); return }
    if (archivedVersion) {
      setBusy('layout')
      try { await openEditedDelivery(archivedVersion) }
      catch (error) { setNotice({ kind: 'error', text: errorText(error) }) }
      finally { setBusy('') }
    }
    else await saveVersion()
  }
  return <>
    {showTemplates && <ResumeTemplateLibrary source={templateSource} onApply={canApplyTemplate ? applyCurrentTemplate : undefined} disabled={Boolean(busy)} />}
    {loadError ? <div className="web-notice" hidden={showTemplates} role="alert">{loadError}<Button variant="outline" onClick={() => { setLoadError(''); setLoadAttempt(value => value + 1) }}>重试连接</Button></div>
      : !loaded ? <div className="flow-skeleton" hidden={showTemplates} role="status">正在读取简历…</div> : <div className="flow-workspace" hidden={showTemplates}>
        <header className="flow-work-head"><div className="flow-document-title">{renaming && preparing ? <input aria-label="简历名称" autoFocus value={title} maxLength={120} onChange={event => setTitle(event.target.value)} onBlur={() => { if (!title.trim()) setTitle('我的简历'); setRenaming(false) }} onKeyDown={event => { if (event.key === 'Enter' || event.key === 'Escape') event.currentTarget.blur() }} /> : <h1>{preparing && hasMaterial ? <button title="重命名" onClick={() => setRenaming(true)}>{displayTitle}</button> : displayTitle}</h1>}{saveState && <span className="flow-save-state">{saveState}</span>}</div><div className="web-actions"><Button variant="ghost" disabled={Boolean(busy)} onClick={() => setPanel('sources')}>文档操作</Button><Button variant="ghost" disabled={Boolean(busy)} onClick={() => setPanel('online-experience')}>在线经历</Button>{viewing && previewVersion && !artifact && <a className="flow-link" href={`${API_BASE}/api/resumes/documents/${encodeURIComponent(previewVersion.id)}/web`} target="_blank" rel="noopener noreferrer">查看网页版</a>}{viewing && <Button variant="outline" disabled={Boolean(busy) || !artifact && !pdfCurrent} onClick={() => void finishPdf(true)}>用于投递</Button>}{(!preparing || hasMaterial && targetText.trim()) && <Button disabled={Boolean(busy) || viewing && !artifact && (!previewVersion || !pdfCurrent)} onClick={() => void primaryAction()}>{primaryLabel}</Button>}</div></header>
        <div className="flow-target-tools">
          <Link className={templateStyles.libraryLink} href={templateHref} onNavigate={event => { event.preventDefault(); openWorkspaceView(templateHref) }}>
            <LayoutTemplate size={18} aria-hidden="true" />简历模板库
          </Link>
          {timelineSources.length > 0 && <Button variant="outline" size="sm" disabled={Boolean(busy)} onClick={() => setPanel('experience-timeline')}>工作经历时间轴</Button>}
        </div>
        {(notice || draftWarning) && <div className="flow-inline-notices">{notice && <p className="web-notice" role={notice.kind === 'error' ? 'alert' : 'status'}>{notice.text}</p>}{draftWarning && <p className="web-notice" role="alert">{draftWarning}</p>}</div>}
        {busy && <p className="web-progress" role="status">{busy === 'profile' ? '正在检索岗位样本…' : busy === 'generate' ? '正在整理并校验真实经历…' : busy === 'preview' ? '正在渲染实际 PDF…' : '正在处理当前文档…'}</p>}
        {generatedContent && <ResumeProjectQuality content={generatedContent} busy={Boolean(busy)} onEdit={editMaterialContext} />}
        {!preparing && !viewing && <div className="flow-work-context"><span>{jobTitle}</span><button className="flow-link" disabled={Boolean(busy)} onClick={editMaterialContext}>修改材料与目标</button></div>}
        {(hasMaterial || shownPdf) && !viewing && <div className="flow-mobile-views" aria-label="工作区视图"><button aria-pressed={mobileView === 'edit'} onClick={() => setMobileView('edit')}>编辑</button><button aria-pressed={mobileView === 'preview'} onClick={() => setMobileView('preview')}>预览</button></div>}
        <input ref={upload} type="file" className="sr-only" aria-label="导入简历" tabIndex={-1} accept=".pdf,.docx,.txt,.md,.markdown" onChange={event => { const file = event.target.files?.[0]; if (file) void receiveFile(file) }} />
        <div className={`flow-editor-grid ${emptyWorkspace ? 'flow-empty-grid' : ''} ${viewing ? 'flow-layout-grid' : ''}`} data-mobile-view={viewing ? 'preview' : mobileView}>
          <section className="flow-control" aria-label="当前简历操作">
            {artifact ? <><h2>已确认成品</h2><p className="flow-muted">{artifact.title} · {artifact.pages} 页</p><div className="flow-subheading"><Button variant="outline" disabled={Boolean(busy)} onClick={editOriginalPdf}>自由编辑原稿</Button></div>{!artifact.documentId && <button className="flow-link" disabled={Boolean(busy)} onClick={() => void extractUploadedPdf()}>提取文字并优化</button>}<button className="flow-link" onClick={() => setPanel('sources')}>查看来源与历史</button>{artifact.documentId && <button className="flow-link" onClick={() => { const document = documents.find(item => item.id === artifact.documentId); if (document) { setArtifact(null); void openDelivery(document) } }}>以当前内容另作排版</button>}</>
              : preparing ? <>
                {!hasMaterial && !textEntry ? <div className="flow-material-empty" onDragOver={event => event.preventDefault()} onDrop={event => { event.preventDefault(); const file = event.dataTransfer.files[0]; if (file) void receiveFile(file) }}><FileText size={34} strokeWidth={1.3} aria-hidden="true" /><h2>导入你的简历</h2><p>拖入文件，或选择一份已有简历</p><Button disabled={Boolean(busy)} onClick={() => upload.current?.click()}>选择文件</Button><button className="flow-link" onClick={() => setTextEntry(true)}>从文字开始</button><HelpTip label="支持的文件">PDF、DOCX、TXT、Markdown，内容导入最大 5 MB。保留 PDF 原稿编辑最大 25 MB、30 页。</HelpTip></div> : <>
                  {textEntry ? <><div className="flow-section-heading"><h2>经历材料</h2><HelpTip label="经历材料">保留真实项目、本人贡献、时间和指标来源。最多 50,000 字。原始文字会随文档暂存。</HelpTip><button className="flow-link" onClick={() => { setTextEntry(false); if (!hasMaterial) setMobileView('edit') }}>{hasMaterial ? '收起' : '改为上传'}</button></div><label className="web-field"><span className="sr-only">实际经历</span><textarea autoFocus aria-label="实际经历" rows={hasMaterial ? 10 : 12} value={content} maxLength={50000} disabled={Boolean(busy)} onChange={event => { setContent(event.target.value); setReview(null) }} placeholder="粘贴已有简历或真实经历" />{content.length >= 45000 && <span className="flow-muted">{content.length.toLocaleString()} / 50,000</span>}</label></> : <div className="flow-material-summary"><div className="flow-section-heading"><h2>经历材料</h2><button className="flow-link" disabled={Boolean(busy)} onClick={() => setTextEntry(true)}>编辑</button><button className="flow-link" disabled={Boolean(busy)} onClick={() => upload.current?.click()}>更换文件</button></div><p>{content.slice(0,170)}{content.length > 170 ? '…' : ''}</p></div>}
                  {importWarnings.length > 0 && <ul className="flow-import-warnings">{importWarnings.map(item => <li key={item}>{item}</li>)}</ul>}
                  {hasMaterial && <><fieldset className="flow-task-intent"><legend>你想怎样处理材料？</legend><label><input type="radio" name="material-intent" checked={inputKind === 'resume'} onChange={() => { setInputKind('resume'); setGenerated(null) }} />优化已有简历</label><label><input type="radio" name="material-intent" checked={inputKind === 'notes'} onChange={() => { setInputKind('notes'); setGenerated(null) }} />从零散经历成稿</label></fieldset><label className="web-field"><span className="web-heading-help">目标岗位或 JD <HelpTip label="目标岗位或 JD">填写岗位名称会检索公开岗位能力；完整 JD 用于该岗位适配。只调整排版无需填写。</HelpTip></span><textarea aria-label="目标岗位或 JD" rows={3} maxLength={12000} disabled={Boolean(busy)} value={targetText} onChange={event => { setTargetText(event.target.value); setJobTitle(''); setJobDescription(''); setReview(null) }} placeholder="输入岗位名，或粘贴 JD" /></label><div className="flow-target-tools"><button className="flow-link" disabled={Boolean(busy)} onClick={() => setPanel('directory')}>选岗位{targetText.trim() && !targetText.includes('\n') && targetText.length <= 120 ? ' · ' + (market || '中国大陆') : ''}</button><button className="flow-link" disabled={Boolean(busy)} onClick={() => { setResearchVisited(true); setPanel('research') }}>{caseRefs ? '已选写法参考' : '写法参考'}</button>{caseRefs && <button className="flow-link" onClick={() => setCaseRefs('')}>清除参考</button>}</div><div className="flow-typeset-action"><button className="flow-link" disabled={Boolean(busy) || !title.trim()} onClick={async () => { setBusy('save'); try { const document = dirty || !selected ? await persist() : selected; await openDelivery(document) } catch (error) { setNotice({ kind: 'error', text: errorText(error) }) } finally { setBusy('') } }}>只调整排版 →</button></div></>}
                </>}
              </> : viewing ? <>
                <h2>预览成品</h2><p className="flow-muted">{previewVersion?.title}</p><p className="flow-muted">{pdfCurrent && pdfPreview ? `${pdfPreview.pages} 页 · 当前排版` : '正在准备实际分页'}</p>
                <div className="flow-subheading"><Button variant="outline" disabled={Boolean(busy)} onClick={() => setPanel('layout')}>调整版式</Button></div><button className="flow-link" disabled={Boolean(busy)} onClick={() => void editOriginalPdf()}>自由编辑 PDF</button><button className="flow-link" disabled={Boolean(busy)} onClick={() => { setReferenceVisited(true); setPanel('reference') }}>分析参考样式</button>
                {review || generated ? <button className="flow-link" disabled={Boolean(busy)} onClick={() => goStep(4)}>返回内容核对</button> : <button className="flow-link" disabled={Boolean(busy)} onClick={editMaterialContext}>继续修改材料</button>}
                {!pdfCurrent && !busy && <Button variant="outline" onClick={() => void previewPdf()}>重试 PDF 预览</Button>}
              </> : generated ? <><h2>核对生成内容</h2>{!rawCurrent && <p className="web-notice" role="alert">材料或目标已经变化，请重新整理后再确认。</p>}<p className="flow-muted">原项目、个人贡献及指标依据须与实际材料一致。</p><label className="web-field">简历正文<textarea aria-label="简历正文" rows={23} value={generated.markdown.split(/^##\s*核验底稿\s*$/m)[0].trim()} disabled={Boolean(busy)} onChange={e => { const parts = generated.markdown.split(/^##\s*核验底稿\s*$/m); setGenerated({ ...generated, markdown: e.target.value + (parts.length > 1 ? '\n\n## 核验底稿\n' + parts.slice(1).join('\n') : '') }) }} /></label><details><summary>核验底稿与指标依据</summary><pre className="web-markdown">{generated.markdown.split(/^##\s*核验底稿\s*$/m).slice(1).join('\n') || '请核对生成正文和原始材料。'}</pre></details></>
                : review ? <><h2>核对内容</h2>{review.analysis.questions.length > 0 && <details className="flow-fact-summary"><summary>事实与材料待核对 · {review.analysis.questions.length}</summary><ul>{review.analysis.questions.map(item => <li key={item}>{item}</li>)}</ul><button className="flow-link" onClick={() => goStep(1)}>补充原始材料</button></details>}{suggestions}<div className="web-actions"><button className="flow-link" disabled={Boolean(busy)} onClick={() => setPanel('projects')}>调整项目与排序</button><button className="flow-link" onClick={() => { setResearchVisited(true); setPanel('research') }}>找写法参考</button><button className="flow-link" onClick={() => setPanel('analysis')}>查看岗位分析</button></div></> : <><h2>准备内容</h2><Button onClick={() => goStep(1)}>返回材料</Button></>}
          </section>
          <section className="flow-document-canvas" hidden={emptyWorkspace} aria-label="简历内容与版式预览">
            {artifact ? <ArtifactPreview artifact={artifact} /> : shownPdf ? <>
              <div className="flow-preview-tools">
                <span>{viewing ? '实际 PDF' : '版式预览'} · {shownPdf.pages} 页</span>
                {updatingDraftPdf ? (draftPreviewError
                  ? <button className="flow-link" onClick={() => setDraftPreviewFailure(null)}>重试更新</button>
                  : <span role="status">{showDraftPdf ? '更新中…' : '等待输入内容'}</span>)
                  : <button className="flow-link" onClick={() => void previewPdf()}>刷新预览</button>}
              </div>
              {updatingDraftPdf && draftPreviewError && <p className="web-notice" role="alert">{draftPreviewError}</p>}
              <div className="flow-pdf-pages">{shownPdf.images.map((src,index) => <figure key={index}><Image src={src} alt={`PDF 第 ${index + 1} 页`} width={992} height={1403} unoptimized /><figcaption>第 {index + 1} / {shownPdf.pages} 页</figcaption></figure>)}{shownPdf.truncated && <p className="flow-muted">预览展示前 8 页，完整 PDF 包含全部页面。</p>}</div>
            </>
              : viewing ? <div className="flow-canvas-empty" role="status"><FileText size={28} /><h2>{busy ? '正在生成实际 PDF…' : '预览尚未完成'}</h2>{!busy && <Button variant="outline" onClick={() => void previewPdf()}>重试预览</Button>}</div>
                : showDraftPdf ? <div className="flow-canvas-empty"><FileText size={28} />{draftPreviewError
                    ? <><p role="alert">{draftPreviewError}</p><Button variant="outline" onClick={() => setDraftPreviewFailure(null)}>重试预览</Button></>
                    : <h2 role="status">正在更新版式预览…</h2>}</div>
                  : <><div className="flow-preview-tools"><span>当前内容预览</span><span>确认内容后生成实际 PDF</span></div>{content.trim() || generated ? <article className="flow-text-paper"><ResumeText content={previewContent} /></article> : <div className="flow-canvas-empty"><FileText size={28} /><h2>从你的经历开始</h2><p>上传或粘贴后，内容会显示在这里。</p></div>}</>}
          </section>
        </div>
        <SidePanel open={panel === 'sources' || area === 'library'} title="文档操作" onClose={closePanel}>
          {sourceSelector}<div className="web-actions"><Button variant="outline" disabled={Boolean(busy) || !content.trim()} onClick={() => void save()}>保存当前资料</Button>{selected && <Button variant="ghost" disabled={Boolean(busy)} onClick={() => void save(true)}>另存资料</Button>}{selected && <Button variant="ghost" disabled={Boolean(busy)} onClick={() => choose(selectedId)}>重新载入</Button>}</div>{legacyDraft && <div className="flow-subheading"><Button variant="outline" disabled={Boolean(busy)} onClick={restoreLegacyDraft}>恢复原经历生成草稿</Button></div>}<h3 className="flow-subheading">已保存内容</h3>{documents.map(item => <div key={item.id} className="flow-source-row"><div><strong>{item.title}</strong><span>{date(item.updatedAt)}</span></div><Button size="sm" variant="ghost" disabled={Boolean(busy)} onClick={() => { closePanel(); if (item.kind === 'VERSION') void openDelivery(item); else choose(item.id) }}>{item.kind === 'VERSION' ? '预览' : '编辑'}</Button></div>)}{!viewing && <details className="flow-subheading"><summary>导入与导出</summary><div className="web-actions"><Button variant="outline" disabled={!content.trim()} onClick={() => exportText('source')}>导出原始资料 TXT</Button><Button variant="outline" disabled={!content.trim() && !generated} onClick={() => exportText('body')}>导出正文 Markdown</Button>{generated && <><Button variant="outline" onClick={() => exportText('evidence')}>导出含核验底稿的 Markdown</Button><label className="flow-link">载入经历 Markdown<input type="file" className="sr-only" accept=".md,text/markdown" onChange={event => { if (event.target.files?.[0]) void loadGeneratedFile(event.target.files[0]); event.target.value = '' }} /></label></>}</div></details>}<h3 className="flow-subheading">修改记录</h3>{reviews.map(item => <button className="flow-source-row" key={item.id} disabled={Boolean(busy)} onClick={() => { closePanel(); void openReview(item) }}><strong>{item.jobTitle}</strong><span>{date(item.createdAt)}</span></button>)}
        </SidePanel>
        {panel === 'online-experience' && <OnlineExperience sources={documents} onClose={closePanel} />}
        <SidePanel open={panel === 'experience-timeline'} title="工作经历时间轴" onClose={closePanel} wide>
          {panel === 'experience-timeline' && <ExperienceTimeline sources={timelineSources} scope={(timelineDocument?.id ?? selectedId) || 'draft'} onApply={saveTimelineVersion} />}
        </SidePanel>
        <SidePanel open={panel === 'layout'} title="调整版式" onClose={closePanel} wide><ResumePhotoControl photo={layout.photo} disabled={Boolean(busy)} onChange={photo => changeLayout({ ...layout, photo })} /><ResumeTemplatePicker active={panel === 'layout'} selected={layout.template} disabled={Boolean(busy)} onApply={template => void changeLayout({ ...layout, template })} /><div className="flow-subheading"><label className="web-field">正文字号<select aria-label="正文字号" value={layout.fontSize} disabled={Boolean(busy)} onChange={e => void changeLayout({ ...layout, fontSize: Number(e.target.value) })}>{[10,10.5,11,11.5,12].map(value => <option key={value}>{value}</option>)}</select></label><label className="web-field">行距<select aria-label="行距" value={layout.lineHeight} disabled={Boolean(busy)} onChange={e => void changeLayout({ ...layout, lineHeight: Number(e.target.value) })}>{[1.4,1.5,1.65,1.8,1.9].map(value => <option key={value}>{value}</option>)}</select></label></div><button className="flow-link" onClick={() => { setReferenceVisited(true); setPanel('reference') }}>分析参考样式</button></SidePanel>
        <SidePanel open={panel === 'projects' || step === 3} title="项目与排序" onClose={() => { closePanel(); if (step === 3) setStep(4) }} wide>{review?.analysis.plan && <ResumeProjectPlan key={review.id + ':' + review.revision} plan={review.analysis.plan} projects={review.projects} source={review.sourceContent} educationCanMove={review.educationCanMove} busy={Boolean(busy)} onConfirm={async (choices,educationFirst) => { await confirmProjectPlan(choices, educationFirst); closePanel() }} onBack={closePanel} />}</SidePanel>
        <SidePanel open={panel === 'directory'} title="浏览岗位分类" onClose={closePanel}><label className="web-field"><span className="web-heading-help">招聘地区 <HelpTip label="招聘地区">仅填写岗位名称时，使用此地区检索岗位样本。可按本次求职目标修改。</HelpTip></span><input value={market} maxLength={80} onChange={e => setMarket(e.target.value)} /></label><RolePicker value={jobTitle} defaultExpanded onChange={value => { setJobTitle(value); if (!targetText.includes('\n') && targetText.length < 150) setTargetText(value) }} disabled={Boolean(busy)} /><Button onClick={closePanel}>使用当前岗位</Button></SidePanel>
        <SidePanel open={panel === 'analysis'} title="岗位分析与依据" onClose={closePanel}>{review && <div className="stack"><h3>岗位分析</h3><p>{review.analysis.summary}</p><h3 className="flow-subheading">优势</h3><ul>{review.analysis.strengths.map(item => <li key={item}>{item}</li>)}</ul><h3 className="flow-subheading">差距</h3><ul>{review.analysis.gaps.map(item => <li key={item}>{item}</li>)}</ul><h3 className="flow-subheading">目标 JD</h3><pre className="web-markdown">{review.jobDescription}</pre></div>}</SidePanel>
        <SidePanel open={panel === 'reference' || area === 'reference'} title="分析参考样式" onClose={closePanel} wide>{referenceVisited && <ResumeReferenceAnalysis />}</SidePanel>
        <SidePanel open={panel === 'research' || area === 'research'} title="找写法参考" onClose={closePanel} wide>{researchVisited && <><ResumeResearchCase handoff={researchHandoff} sources={documents} onCompose={composeResearch} onHandoffStarted={() => setResearchHandoff(current => current && { ...current, autoGenerate: false })} /><details className="flow-subheading"><summary>企业检索与研究条件</summary><ExperienceWorkbench sources={documents} initialMaterial={{ id: selectedId, title, content, target: targetText }} researchOnly onReference={value => { setCaseRefs(value); setPanel(null); setNotice({ kind: 'success', text: '已选为写法参考，个人事实仍仅依据你的实际材料。' }) }} onSave={async (generatedTitle,generatedContent) => { const document = await request<ResumeDocument>('/documents', json('POST', { title: generatedTitle, content: generatedContent, revision: 0 })); remember(document); closePanel(); await openDelivery(document) }} /></details></>}</SidePanel>
        <SidePanel open={Boolean(incomingPdf)} title="如何使用这份 PDF" onClose={() => setIncomingPdf(null)}><p>{incomingPdf?.name}</p><div className="flow-subheading web-actions"><Button disabled={Boolean(busy)} onClick={() => void openIncomingPdf()}>保留原稿，自由编辑</Button><Button variant="outline" disabled={Boolean(busy)} onClick={() => { if (incomingPdf) { void importFile(incomingPdf); setIncomingPdf(null) } }}>提取内容并修改</Button></div></SidePanel>
      </div>}
  </>
}
