'use client'

import HelpTip from '@/components/ui/help-tip'

import { useCallback, useEffect, useRef, useState } from 'react'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import styles from './resume.module.css'

type Evidence = { text: string; sources: string[] }
type Draft = {
  id: string; revision: number; markdown: string; jobDescription: string; editedBody: string | null
  heading: string; notice?: string; work: { title: string; body: string; missingEvidence: string; evidence: Evidence[] }[]
}
export type ResearchHandoff = { markdown: string; jobDescription: string; autoGenerate?: boolean }
export type ResearchResumeSelection = { draftId: string; revision: number; sourceId: string; sourceRevision: number; items: number[] }
const draftUrl = `${API_BASE}/api/resumes/research-draft`

export default function ResumeResearchCase({ handoff, onHandoffStarted, sources, onCompose }: {
  handoff: ResearchHandoff | null
  onHandoffStarted: () => void
  sources: { id: string; title: string; revision: number }[]
  onCompose: (selection: ResearchResumeSelection) => Promise<void>
}) {
  const upload = useRef<HTMLInputElement>(null)
  const autoStarted = useRef(false)
  const [markdown, setMarkdown] = useState(handoff?.markdown ?? '')
  const [filename, setFilename] = useState('')
  const [showMarkdown, setShowMarkdown] = useState(false)
  const [jobDescription, setJobDescription] = useState(handoff?.jobDescription ?? '')
  const [draft, setDraft] = useState<Draft | null>(null)
  const [editing, setEditing] = useState<string | null>(null)
  const [busy, setBusy] = useState<'restoring' | 'reading' | 'generating' | 'saving' | null>(handoff ? null : 'restoring')
  const [error, setError] = useState('')
  const [composing, setComposing] = useState(false)
  const [composeOpen, setComposeOpen] = useState(false)
  const [selectedItems, setSelectedItems] = useState<number[]>([])
  const [sourceId, setSourceId] = useState(sources[0]?.id ?? '')
  const legacyCase = Boolean(draft && !draft.markdown.trimStart().startsWith('{'))
  const readyForText = draft !== null && draft.work.length >= 3 && !legacyCase
  const body = draft?.editedBody ?? draft?.work.map(work => `${work.title}　${work.body}`).join('\n\n') ?? ''
  const inputLocked = busy !== null || editing !== null || composing

  useEffect(() => {
    setComposeOpen(false)
    setSelectedItems(draft?.work.map((_, index) => index).slice(0, 4) ?? [])
  }, [draft?.id])

  async function compose() {
    if (!draft || composing) return
    setComposing(true); setError('')
    const source = sources.find(item => item.id === sourceId)
    try {
      await onCompose({ draftId: draft.id, revision: draft.revision, sourceId,
        sourceRevision: source?.revision ?? 0, items: selectedItems })
      setComposeOpen(false)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '保存简历版本失败，请重试')
    } finally { setComposing(false) }
  }

  useEffect(() => {
    if (handoff) return
    const controller = new AbortController()
    async function restoreDraft() {
      try {
        const response = await fetch(draftUrl, {
          cache: 'no-store', signal: AbortSignal.any([controller.signal, AbortSignal.timeout(10_000)]),
        })
        if (response.status === 204) return
        if (!response.ok) throw new Error()
        const saved: Draft = await response.json()
        if (controller.signal.aborted) return
        setMarkdown(saved.markdown)
        setJobDescription(saved.jobDescription)
        setDraft(saved)
      } catch {
        if (!controller.signal.aborted) setError('无法读取已保存的研究草稿，请刷新页面重试。')
      } finally {
        if (!controller.signal.aborted) setBusy(null)
      }
    }
    void restoreDraft()
    return () => controller.abort()
  }, [handoff])

  async function saveEdits() {
    if (!draft || editing === null || !editing.trim() || busy) return
    setError('')
    setBusy('saving')
    try {
      const response = await fetch(draftUrl, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ id: draft.id, revision: draft.revision, body: editing }),
        signal: AbortSignal.timeout(10_000),
      })
      if (!response.ok) {
        const result = await response.json().catch(() => ({}))
        throw new Error(result.message || '无法保存草稿，请重试。')
      }
      setDraft({ ...draft, revision: draft.revision + 1, editedBody: editing })
      setEditing(null)
    } catch (failure) {
      setError(failure instanceof Error && failure.name !== 'TimeoutError' ? failure.message : '保存等待超时，请刷新后核对保存结果。')
    } finally {
      setBusy(null)
    }
  }

  async function readCase(file: File) {
    setError('')
    if (!/\.md$/i.test(file.name) || file.size === 0 || file.size > 150_000) {
      setError('请选择一份 150 KB 以内的 Markdown 案例文件')
      return
    }
    setBusy('reading')
    try {
      const text = await file.text()
      if (!text.trim()) throw new Error('案例文件为空')
      setMarkdown(text)
      setFilename(file.name)
      setDraft(null)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : '无法读取案例文件')
    } finally {
      setBusy(null)
    }
  }

  const generate = useCallback(async (markdown: string, jobDescription: string) => {
    setError('')
    setDraft(null)
    setBusy('generating')
    try {
      const response = await fetch(`${API_BASE}/api/resumes/research-case`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ markdown, jobDescription }),
        signal: AbortSignal.timeout(105_000),
      })
      const result = await response.json()
      if (!response.ok) throw new Error(result.message || '无法生成案例草稿，请重试')
      setDraft(result)
    } catch (failure) {
      setError(failure instanceof Error && failure.name !== 'TimeoutError' ? failure.message : '生成超时，请重试')
    } finally {
      setBusy(null)
    }
  }, [])

  useEffect(() => {
    if (!handoff?.autoGenerate || autoStarted.current) return
    autoStarted.current = true
    onHandoffStarted()
    void generate(handoff.markdown, handoff.jobDescription)
  }, [generate, handoff, onHandoffStarted])

  return <>
    <div className={styles.areaHeader}>
      <div><h2>研究案例</h2><HelpTip label="操作提示"><p>导入公开案例或独立模拟练习，生成可复制的简历文本。</p></HelpTip></div>
    </div>
    <form className={styles.compactUpload} onSubmit={event => { event.preventDefault(); if (markdown.trim() && !inputLocked) void generate(markdown, jobDescription) }}>
      <div className={styles.compactToolbar}>
        <label className="sr-only" htmlFor="research-case-file">已选案例 JSON 或 Markdown</label>
        <input id="research-case-file" ref={upload} className="sr-only" tabIndex={-1} type="file" accept=".md,text/markdown" disabled={inputLocked}
          onChange={event => {
            const file = event.target.files?.[0]
            event.target.value = ''
            if (file) void readCase(file)
          }} />
        <Button type="button" variant="outline" disabled={inputLocked} onClick={() => upload.current?.click()}>导入案例文件</Button>
        <Button type="button" variant="ghost" aria-expanded={showMarkdown} aria-controls="research-case-source" disabled={inputLocked}
          onClick={() => setShowMarkdown(!showMarkdown)}>{showMarkdown ? '收起案例文本' : '粘贴案例'}</Button>
        <Button type="submit" disabled={!markdown.trim() || inputLocked}>{busy === 'generating' ? '正在生成…' : '生成署名草稿'}</Button>
      </div>
      <div className={styles.compactNotes}>
        <HelpTip label="操作提示"><p>每次接收一份案例。公开案例由工作台模型生成，独立模拟练习使用已复核的条目。</p></HelpTip>
        <HelpTip label="操作提示"><p>本机保存最近一次生成的研究草稿。生成新草稿后会替换已有草稿。</p></HelpTip>
      </div>
      {busy === 'restoring' && <p className={styles.hint} role="status">正在读取上次的研究草稿…</p>}
      {busy === 'reading' && <p className={styles.hint} role="status">正在读取案例文件…</p>}
      {!busy && markdown.trim() && <p className={styles.hint} role="status">{filename ? `已导入 ${filename}` : '已载入案例文本'}</p>}
      <div id="research-case-source" hidden={!showMarkdown}>
        {showMarkdown && <div className={styles.caseText}>
          <label className={styles.label} htmlFor="research-case-markdown">案例 JSON 或 Markdown</label>
          <textarea id="research-case-markdown" className={styles.textarea} autoFocus readOnly={inputLocked}
            maxLength={150_000} value={markdown} placeholder="粘贴「复制到 Get Jobs」得到的案例"
            onChange={event => { setMarkdown(event.target.value); setFilename(''); setDraft(null); setError('') }} />
        </div>}
      </div>
      <details className={`${styles.evidence} ${styles.caseText}`}>
        <summary>目标岗位描述（可选）</summary>
        <label className="sr-only" htmlFor="research-case-jd">目标岗位描述（可选）</label>
        <textarea id="research-case-jd" className={styles.textarea} maxLength={12_000} value={jobDescription}
          onChange={event => { setJobDescription(event.target.value); setDraft(null); setError('') }} disabled={inputLocked} />
      </details>
      {editing === null && error && <p className={`${styles.reason} ${styles.error}`} role="alert">{error}</p>}
      {busy === 'generating' && <p className="sr-only" role="status">正在根据案例证据生成草稿…</p>}
    </form>
    {draft && <section className={styles.caseDraft} aria-label="简历文本与核验底稿">
      <h3>简历文本</h3>
      <p className={styles.hint} role="status">研究草稿已保存到本机。</p>
      {readyForText ? <>
        {editing === null ? <textarea aria-label="可复制的简历文本" className={styles.textarea} readOnly
          value={`${draft.heading}\n\n${body}`} />
          : <textarea aria-label="编辑草稿正文" className={styles.textarea} autoFocus readOnly={busy === 'saving'}
            maxLength={50_000} value={editing} onChange={event => setEditing(event.target.value)} />}
        <div className={styles.compactToolbar}>
          {editing === null ? <>
            <Button type="button" onClick={() => setComposeOpen(!composeOpen)} disabled={composing}>选入简历</Button>
            <Button type="button" variant="outline" disabled={composing} onClick={() => { setEditing(body); setError('') }}>编辑草稿</Button>
          </> : <>
            <Button type="button" disabled={busy === 'saving' || !editing.trim()} onClick={() => void saveEdits()}>
              {busy === 'saving' ? '正在保存…' : '保存编辑'}
            </Button>
            <Button type="button" variant="ghost" disabled={busy === 'saving'} onClick={() => { setEditing(null); setError('') }}>取消编辑</Button>
          </>}
        </div>
        {composeOpen && editing === null && <section className={styles.panel} aria-label="选入简历">
          <h3>选择工作要点和目标简历</h3>
          <p className={styles.hint}>{draft.editedBody !== null
            ? '已保存的编辑将整段选入。' : '每个项目选择 3–4 条工作要点。'}
            {' '}模拟标识和原贡献者会随正文保留。</p>
          {draft.work.map((work, index) => <label className={styles.selectionLabel} key={work.title}>
            <input type="checkbox" checked={selectedItems.includes(index)} disabled={composing || draft.editedBody !== null}
              onChange={event => setSelectedItems(current => event.target.checked
                ? [...current, index] : current.filter(item => item !== index))} />{work.title}
          </label>)}
          <label className={styles.label} htmlFor="research-resume-source">选择要追加经历的简历</label>
          <p className={styles.hint}>选中的简历原文逐字保留，合并结果另存为新版本。</p>
          <select id="research-resume-source" className={styles.select} value={sourceId} disabled={composing}
            onChange={event => setSourceId(event.target.value)}>
            {sources.map(source => <option key={source.id} value={source.id}>{source.title}</option>)}
            <option value="">新建简历</option>
          </select>
          <div className={styles.actions}>
            <Button type="button" disabled={composing || selectedItems.length < 3 || selectedItems.length > 4}
              onClick={() => void compose()}>{composing ? '正在保存…' : '保存为新版本并排版'}</Button>
          </div>
        </section>}
        {editing !== null && error && <p className={`${styles.reason} ${styles.error}`} role="alert">{error}</p>}
      </>
        : <p role="status" className={styles.notice}>{legacyCase ? "旧版案例可查看草稿。请从研究面板复制新版结构化案例以生成正式文本。"
          : `已保留 ${draft.work.length} 条待交接内容。至少 3 条不同的工作要点齐备后，才生成整段简历文本。`}</p>}
      {draft.notice && <p role="status" className={styles.notice}>{draft.notice}</p>}
      {(editing !== null || draft.editedBody !== null) && <h3>生成时的核验底稿</h3>}
      <h4 className={styles.summary}>{draft.heading}</h4>
      {draft.work.map(work => <article className={styles.suggestion} key={work.title}>
        <h4 className={styles.cardTitle}>{work.title}</h4>
        <p className={styles.summary}>{work.body}</p>
        <p className={styles.reason}><strong>待补或待核验</strong>　{work.missingEvidence}</p>
        <details className={styles.evidence}>
          <summary>核验证据与原始来源</summary>
          {work.evidence.map((item, index) => <blockquote key={index}>{item.text}{' '}
            {item.sources.map((href, link) => <a key={href} className={styles.textLink} href={href}
              target="_blank" rel="noreferrer">原始来源 {link + 1}{' '}</a>)}
          </blockquote>)}
        </details>
      </article>)}
    </section>}
  </>
}
