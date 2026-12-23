'use client'

import { useEffect, useRef, useState, type DragEvent } from 'react'
import Link from 'next/link'
import { useRouter } from 'next/navigation'
import { BookOpenText, BriefcaseBusiness, ChevronRight, ClipboardList, FileCheck2, FileText, LayoutTemplate, PenLine, RefreshCw, Search, Upload } from 'lucide-react'
import { Button } from '@/components/ui/button'
import SidePanel from '@/components/ui/side-panel'
import HelpTip from '@/components/ui/help-tip'
import { documentUrl, timeLabel, workspaceRequest, type Workspace, type ResumeArtifact, type ResumeDocument } from '@/lib/workspace'
import styles from './home.module.css'
import templateStyles from './resume/resume-templates.module.css'

type LocalDraft = { documentId: string; title: string; content: string; revision: number; step?: number; jobTitle?: string }
type ResumeKind = 'source' | 'version' | 'pdf'
type ResumeRow = { id: string; title: string; time: string; status: string; href: string; detail: string; kind: ResumeKind }
const filters = [
  { id: 'all', label: '全部' },
  { id: 'source', label: '原始资料' },
  { id: 'version', label: '简历版本' },
  { id: 'pdf', label: 'PDF 成品' },
] as const
const actionGroups = [
  { title: '准备材料', actions: [
    { id: 'resume', label: '做简历', detail: '导入已有简历，或从经历材料开始。', Icon: PenLine },
    { id: 'references', label: '生成经历参考', detail: '按岗位查企业，逐家生成、预览和保存参考。', href: '/references', Icon: BookOpenText },
  ] },
  { title: '找工作', actions: [
    { id: 'jobs', label: '找岗位', detail: '按平台搜索岗位和公司，查看完整 JD。', href: '/jobs', Icon: BriefcaseBusiness },
    { id: 'applications', label: '跟进投递', detail: '查看投递任务的进度和平台记录。', href: '/applications', Icon: ClipboardList },
  ] },
]
const draftKey = 'getjobs.resume.draft.v1'
export default function ResumeHome() {
  const router = useRouter()
  const [workspace, setWorkspace] = useState<Workspace | null>(null), [artifacts, setArtifacts] = useState<ResumeArtifact[]>([])
  const [draft, setDraft] = useState<LocalDraft | null>(null), [error, setError] = useState(''), [attempt, setAttempt] = useState(0)
  const [query, setQuery] = useState(''), [sourcesOpen, setSourcesOpen] = useState(false), [busy, setBusy] = useState(false)
  const [filter, setFilter] = useState<(typeof filters)[number]['id']>('all')
  const [showAll, setShowAll] = useState(false)
  const uploadInput = useRef<HTMLInputElement>(null), uploading = useRef(false), dragDepth = useRef(0)
  const [dragging, setDragging] = useState(false), [uploadName, setUploadName] = useState('')
  const [uploaded, setUploaded] = useState<{ name: string; warnings: string[] } | null>(null)
  useEffect(() => {
    const controller = new AbortController()
    Promise.all([workspaceRequest<Workspace>('/api/resumes', { signal: controller.signal }), workspaceRequest<ResumeArtifact[]>('/api/resumes/artifacts', { signal: controller.signal })])
      .then(([workspace, files]) => { if (!controller.signal.aborted) { setWorkspace(workspace); setArtifacts(files); setError('') } })
      .catch(error => { if (!controller.signal.aborted) setError(error.message) })
    try { const value = JSON.parse(localStorage.getItem(draftKey) || 'null'); if (value && typeof value.content === 'string' && value.content.trim()) setDraft(value) } catch { /* Server records remain visible. */ }
    return () => controller.abort()
  }, [attempt])
  async function startNew() {
    setBusy(true); setError('')
    try {
      if (draft?.content.trim()) {
        const saved = workspace?.documents.find(item => item.id === draft.documentId)
        if (!saved || saved.content !== draft.content || saved.title !== draft.title) {
          const editing = saved?.kind === 'MASTER'
          await workspaceRequest('/api/resumes/documents' + (editing ? '/' + saved.id : ''), { method: editing ? 'PUT' : 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ title: draft.title || '我的简历', content: draft.content, revision: draft.revision }) })
        }
      }
      router.push('/resume?new=1')
    } catch (error) { setError(error instanceof Error ? error.message : '上一份草稿未能保存，请先继续处理。') }
    finally { setBusy(false) }
  }
  async function uploadLocal(file: File) {
    if (busy || uploading.current || !workspace) return
    setError(''); setUploaded(null)
    if (!/\.(pdf|docx|txt|md|markdown)$/i.test(file.name)) { setError('支持 PDF、DOCX、TXT 和 Markdown；DOC 文件请先另存为 DOCX。'); return }
    if (!file.size || file.size > 5 * 1024 * 1024) { setError('请选择非空且不超过 5 MB 的简历文件。'); return }
    uploading.current = true; setBusy(true); setUploadName(file.name)
    try {
      const form = new FormData()
      form.append('file', file, file.name.replace(/\.markdown$/i, '.md'))
      if (/\.pdf$/i.test(file.name)) {
        const artifact = await workspaceRequest<ResumeArtifact>('/api/resumes/artifacts', { method: 'POST', body: form })
        setArtifacts(current => [artifact, ...current])
        setUploaded({ name: file.name, warnings: [] })
      } else {
        const result = await workspaceRequest<{ content: string; warnings: string[] }>('/api/resumes/import', { method: 'POST', body: form })
        const document = await workspaceRequest<ResumeDocument>('/api/resumes/documents', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ title: file.name.replace(/\.[^.]+$/, '').trim().slice(0,120) || '上传的简历', content: result.content, revision: 0 }) })
        setWorkspace(current => current && { ...current, documents: [document, ...current.documents] })
        setUploaded({ name: file.name, warnings: result.warnings || [] })
      }
      setQuery('')
      setFilter('all')
    } catch (error) { setError(error instanceof Error ? error.message : '上传失败，请重试。') }
    finally { uploading.current = false; setBusy(false); setUploadName(''); if (uploadInput.current) uploadInput.current.value = '' }
  }
  function dragEnter(event: DragEvent<HTMLDivElement>) {
    if (!event.dataTransfer.types.includes('Files')) return
    event.preventDefault(); dragDepth.current++; setDragging(true)
  }
  function dropFile(event: DragEvent<HTMLDivElement>) {
    if (!event.dataTransfer.types.includes('Files')) return
    event.preventDefault(); dragDepth.current = 0; setDragging(false)
    if (event.dataTransfer.files.length !== 1) { setError('请每次上传一份简历。'); return }
    void uploadLocal(event.dataTransfer.files[0])
  }
  const documents = workspace?.documents.filter(item => !artifacts.some(file => file.documentId === item.id && file.documentRevision === item.revision)) ?? []
  const allRows = [
    ...artifacts.map<ResumeRow>(item => ({
      id: item.id, title: item.title, time: item.createdAt, status: '已确认成品', kind: 'pdf',
      href: '/resume?artifact=' + encodeURIComponent(item.id),
      detail: [item.pages + ' 页', item.source === 'EDITED' ? '原稿编辑' : item.source === 'PDF' ? '上传 PDF' : '已核对文件'].join(' · '),
    })),
    ...documents.map<ResumeRow>(item => ({
      id: item.id, title: item.title, time: item.updatedAt, href: documentUrl(item),
      kind: item.kind === 'VERSION' ? 'version' : 'source',
      status: item.kind === 'VERSION' ? '内容已核对' : '资料',
      detail: item.kind === 'VERSION' ? '预览与排版' : '可编辑的原始经历',
    })),
  ].sort((first, second) => second.time.localeCompare(first.time))
  const savedDraft = workspace?.documents.find(item => item.id === draft?.documentId)
  const activeDraft = draft && (draft.content !== savedDraft?.content || draft.title !== savedDraft?.title || draft.step === 4) ? draft : null
  const searchTerm = query.trim().toLocaleLowerCase()
  const rows = showAll
    ? allRows.filter(item => (filter === 'all' || item.kind === filter) && item.title.toLocaleLowerCase().includes(searchTerm))
    : allRows.slice(0, 3)
  return <div className={`flow-home-upload ${dragging ? 'is-dragging' : ''}`} onDragEnter={dragEnter} onDragOver={event => { if (event.dataTransfer.types.includes('Files')) event.preventDefault() }} onDragLeave={event => { if (!event.dataTransfer.types.includes('Files')) return; dragDepth.current = Math.max(0, dragDepth.current - 1); if (!dragDepth.current) setDragging(false) }} onDrop={dropFile}>
    <div className={styles.home}>
      <header className={styles.header}>
        <h1>求职工作台</h1>
        <Link className={templateStyles.libraryLink} href="/resume/templates"><LayoutTemplate size={18} aria-hidden="true" />简历模板库</Link>
      </header>
      <nav className={styles.launcher} aria-label="工作台入口">
        {actionGroups.map(group => <section className={styles.actionGroup} key={group.title}>
          <h2>{group.title}</h2>
          {group.actions.map(({ id, label, detail, href, Icon }) => {
            const content = <>
              <span className={styles.entryIcon}><Icon size={21} aria-hidden="true" /></span>
              <span className={styles.entryText}><strong>{label}</strong><span id={id + '-entry-detail'}>{detail}</span></span>
              <ChevronRight size={18} className={styles.entryArrow} aria-hidden="true" />
            </>
            const attributes = { className: styles.entry, 'aria-label': label, 'aria-describedby': id + '-entry-detail' }
            return href
              ? <Link key={id} href={href} {...attributes}>{content}</Link>
              : <button key={id} type="button" disabled={busy || !workspace} onClick={startNew} {...attributes}>{content}</button>
          })}
        </section>)}
      </nav>

      <input ref={uploadInput} type="file" className="sr-only" tabIndex={-1} aria-label="本地上传简历" accept=".pdf,.docx,.txt,.md,.markdown" onChange={event => { const file = event.target.files?.[0]; if (file) void uploadLocal(file); event.target.value = '' }} />
      {dragging && <div className="flow-local-drop-hint" role="status"><Upload size={26} aria-hidden="true" /><strong>松开以上传简历</strong></div>}
      {uploadName && <p className="web-progress" role="status">正在导入 {uploadName}</p>}
      {uploaded && <div className="web-notice" role="status">已上传：{uploaded.name}{uploaded.warnings.length > 0 && <ul className="flow-import-warnings">{uploaded.warnings.map(item => <li key={item}>{item}</li>)}</ul>}</div>}
      {error && <div className="web-notice" role="alert">{error}<Button size="sm" variant="ghost" onClick={() => setAttempt(value => value + 1)}><RefreshCw aria-hidden="true" />重试</Button></div>}

      <section className={styles.library} aria-labelledby="resume-library">
        <div className={styles.libraryTitle}>
          <div><h2 id="resume-library">{showAll ? '全部简历' : '最近的简历'}</h2>{showAll && <span className={styles.total}>{allRows.length} 份</span>}</div>
          <div className={styles.libraryActions}>
            <div className={styles.uploadActions}>
              <Button size="sm" variant={showAll ? 'outline' : 'ghost'} disabled={busy || !workspace} onClick={() => uploadInput.current?.click()}>
                <Upload aria-hidden="true" />{uploadName ? '正在上传…' : '本地上传'}
              </Button>
              <HelpTip label="本地上传格式">支持 PDF、DOCX、TXT、Markdown，最大 5 MB；可拖入此页。PDF 保留原稿，其他文件提取为可编辑材料。</HelpTip>
            </div>
            {allRows.length > 0 && <Button variant="ghost" size="sm" aria-expanded={showAll} aria-controls="resume-rows" onClick={() => setShowAll(value => !value)}>{showAll ? '只看最近' : '查看全部'}</Button>}
          </div>
        </div>
        {workspace && activeDraft && <Link className={styles.draftLink} href="/resume">
          <span><strong>继续上次</strong><span>{activeDraft.title || '我的简历'}</span></span>
          <ChevronRight size={16} className={styles.rowArrow} aria-hidden="true" />
        </Link>}
        {!workspace && !error && <div className={styles.loading} role="status"><span className="sr-only">正在读取简历…</span><span /><span /></div>}
        {workspace && <div className={showAll ? styles.list : styles.recentList} id="resume-rows">
          {showAll && <div className={styles.listToolbar}>
            <div className={styles.filters} role="group" aria-label="简历类型">
              {filters.map(item => <button type="button" key={item.id} aria-pressed={item.id === filter} onClick={() => setFilter(item.id)}>{item.label}</button>)}
            </div>
            <div className={styles.listControls}>
              <label className={styles.search}><Search size={16} aria-hidden="true" /><input type="search" aria-label="搜索简历" value={query} onChange={event => setQuery(event.target.value)} placeholder="搜索简历" /></label>
              <Button variant="ghost" size="sm" onClick={() => setSourcesOpen(true)}>管理资料</Button>
            </div>
          </div>}
          {rows.length > 0 ? <>
            {showAll && <div className={styles.listLabels} aria-hidden="true"><span>名称</span><span>状态</span><span>更新时间</span></div>}
            <ul className={styles.rows}>
              {rows.map(item => <li key={item.id} data-kind={item.kind}><Link href={item.href} className={styles.row}>
                <div className={styles.document}>
                  <span className={styles.fileIcon}>{item.kind === 'pdf' ? <FileCheck2 size={18} aria-hidden="true" /> : <FileText size={18} aria-hidden="true" />}</span>
                  <div><h3 title={item.title}>{item.title}</h3>{showAll && <p>{item.detail}</p>}</div>
                </div>
                {showAll && <span className={styles.status}>{item.status}</span>}
                <time dateTime={item.time}>{timeLabel(item.time)}</time>
                <ChevronRight size={16} aria-hidden="true" className={styles.rowArrow} />
              </Link></li>)}
            </ul>
          </> : <div className={styles.emptyList} role="status">
            {allRows.length ? (searchTerm ? '没有匹配的简历。' : '当前类型暂无简历。') : <>
              <p>保存的简历会出现在这里。</p>
              <Link className="flow-link" href="/resume/editor">直接修改原 PDF</Link>
            </>}
          </div>}
        </div>}
      </section>
    </div>
    <SidePanel open={sourcesOpen} title="资料与修改记录" onClose={() => setSourcesOpen(false)}>
      <h3>原始资料</h3>{workspace?.documents.filter(item => item.kind === 'MASTER').map(item => <Link className="flow-source-row" key={item.id} href={documentUrl(item)}><strong>{item.title}</strong><span>{timeLabel(item.updatedAt)}</span></Link>)}
      <h3 className="flow-subheading">修改记录</h3>{workspace?.reviews.map(item => <Link className="flow-source-row" key={item.id} href={'/resume?review=' + encodeURIComponent(item.id)}><strong>{item.jobTitle}</strong><span>{timeLabel(item.createdAt)}</span></Link>)}
      {!workspace?.reviews.length && <p className="flow-muted">完成首次岗位核对后，记录会保存在这里。</p>}
    </SidePanel>
  </div>
}
