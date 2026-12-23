'use client'

import { useEffect, useState } from 'react'
import Image from 'next/image'
import { Button } from '@/components/ui/button'
import SidePanel from '@/components/ui/side-panel'
import { API_BASE } from '@/lib/api'
import { workspaceRequest } from '@/lib/workspace'
import ResumeTemplatePicker from './ResumeTemplatePicker'
import { DEFAULT_LAYOUT, templatePreviewImage, type ResumeLayout, type ResumeTemplate } from './resume-layout'
import sampleLines from './resume-template-sample.json'
import styles from './resume-templates.module.css'

const sample = sampleLines.join('\n')

export type TemplatePreviewSource = {
  title: string
  content: string
  layout: ResumeLayout
  layoutDocumentId?: string
}

type RenderedPages = { images: string[]; totalPages: number; truncated: boolean }
export type TemplateTrial = RenderedPages & Omit<TemplatePreviewSource, 'layoutDocumentId'>

function TemplateDialog({ template, source, onApply, disabled, onClose }: {
  template: ResumeTemplate
  source?: TemplatePreviewSource
  onApply?: (template: ResumeTemplate, trial?: TemplateTrial) => Promise<void>
  disabled: boolean
  onClose: () => void
}) {
  const [trial, setTrial] = useState<TemplateTrial | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  const [applying, setApplying] = useState(false)
  const [applyError, setApplyError] = useState('')
  const sampleImage = source ? null : templatePreviewImage(template.id)
  const title = source?.title ?? template.name
  const content = source?.content ?? sample
  const layout = source?.layout ?? DEFAULT_LAYOUT
  const layoutDocumentId = source?.layoutDocumentId

  useEffect(() => {
    if (sampleImage) return
    const controller = new AbortController()
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(60_000)])
    async function render() {
      const currentLayout = layoutDocumentId
        ? await workspaceRequest<ResumeLayout>(`/api/resumes/documents/${encodeURIComponent(layoutDocumentId)}/layout`, { signal })
        : layout
      const input = { title, content, layout: { ...currentLayout, template: template.id } }
      const endpoint = `${API_BASE}/api/resumes/preview`
      const options: RequestInit = {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(input), signal, cache: 'no-store',
      }
      let response = await fetch(endpoint, options)
      for (let retry = 0; response.status === 429 && retry < 20; retry++) {
        await response.body?.cancel()
        await new Promise(resolve => setTimeout(resolve, 1500))
        response = await fetch(endpoint, options)
      }
      if (!response.ok) {
        const detail = await response.json().catch(() => null)
        throw new Error(detail?.message || '预览失败，请重试。')
      }
      const result: RenderedPages = await response.json()
      if (!result.images.length) throw new Error('没有可显示的预览，请重试。')
      if (!controller.signal.aborted) setTrial({ ...input, ...result })
    }
    void render().catch(reason => {
      if (controller.signal.aborted) return
      setError(reason instanceof Error && reason.name !== 'TimeoutError' ? reason.message : '预览加载超时，请重试。')
    })
    return () => controller.abort()
  }, [attempt, content, layout, layoutDocumentId, sampleImage, template.id, title])

  const currentTrial = trial?.title === title && trial.content === content ? trial : undefined
  async function applyTemplate() {
    if (!onApply || disabled || applying || (source && !currentTrial)) return
    setApplying(true); setApplyError('')
    try { await onApply(template, source ? currentTrial : undefined) }
    catch (error) { setApplyError(error instanceof Error ? error.message : '模板应用失败，请重试。') }
    finally { setApplying(false) }
  }

  const previewLabel = source ? '当前简历' : '样例'
  const images = sampleImage ? [sampleImage] : currentTrial?.images
  return <SidePanel open title={`${template.name} · ${previewLabel}预览`} onClose={() => { if (!applying) onClose() }} wide
    footer={onApply ? <>
      {applyError && <p className="web-notice" role="alert">{applyError}</p>}
      <Button type="button" disabled={disabled || applying || (Boolean(source) && !currentTrial)} onClick={() => void applyTemplate()}>{applying ? '正在应用…' : '应用到当前简历'}</Button>
    </> : undefined}>
    {error ? <div className="web-notice" role="alert">{error} <Button variant="outline" size="sm" onClick={() => { setError(''); setAttempt(value => value + 1) }}>重试预览</Button></div>
      : !images ? <p className="web-progress" role="status">{source ? '正在用当前简历试排…' : '正在生成模板样例…'}</p>
        : <>
          {currentTrial?.truncated && <p className="web-notice">共 {currentTrial.totalPages} 页，预览前 {images.length} 页。</p>}
          {images.map((src, index) => <Image key={index} className={styles.previewPage} src={src} width={992} height={1403} unoptimized alt={`${template.name}${previewLabel}第 ${index + 1} 页`} />)}
        </>}
  </SidePanel>
}

export default function ResumeTemplateLibrary({ source, onApply, disabled = false }: {
  source?: TemplatePreviewSource
  onApply?: (template: ResumeTemplate, trial?: TemplateTrial) => Promise<void>
  disabled?: boolean
} = {}) {
  const [selection, setSelection] = useState<{ template: ResumeTemplate; source?: TemplatePreviewSource } | null>(null)
  return <section className={styles.catalog} aria-labelledby="resume-template-library">
    <header className={styles.catalogHeader}>
      <h1 id="resume-template-library">简历模板库</h1>
      {source && <p>缩略图展示模板样式。点击模板可用当前简历试排，确认后再应用。</p>}
    </header>
    <ResumeTemplatePicker active onPreview={template => setSelection({ template, source })} />
    {selection && <TemplateDialog key={selection.template.id} {...selection} onApply={onApply} disabled={disabled} onClose={() => setSelection(null)} />}
  </section>
}
