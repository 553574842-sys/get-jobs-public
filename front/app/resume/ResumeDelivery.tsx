'use client'

import HelpTip from '@/components/ui/help-tip'

import { useEffect, useRef, useState } from 'react'
import Image from 'next/image'
import Link from 'next/link'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import type { ResumeLayout } from './resume-layout'
import styles from './resume.module.css'

type Document = { id: string; title: string; revision: number }
type Preview = { token: string; title: string; pages: number; width: number; height: number; image: string }
type Current = { exists: boolean; title?: string; fileName?: string; pages?: number; revision?: number; source?: string; updatedAt?: number; previewUrl?: string }
async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await fetch(`${API_BASE}/api/resumes${path}`, { ...options, cache: 'no-store' })
  if (!response.ok) {
    const error = await response.json().catch(() => ({}))
    throw new Error(error.message || '投递附件操作失败，请重试')
  }
  return response.json()
}

export default function ResumeDelivery({ document, layout, disabled, fileOnly = false }: { document?: Document; layout?: ResumeLayout; disabled: boolean; fileOnly?: boolean }) {
  const [preview, setPreview] = useState<Preview | null>(null)
  const [current, setCurrent] = useState<Current | null>(null)
  const [currentError, setCurrentError] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [failed, setFailed] = useState(false)
  const upload = useRef<HTMLInputElement>(null)
  async function loadCurrent() {
    setCurrentError('')
    try { setCurrent(await request<Current>('/delivery-image')) }
    catch { setCurrentError('无法读取当前附件，请重试。') }
  }
  useEffect(() => { void loadCurrent() }, [])

  async function prepare(file?: File) {
    if (!file && !document) return
    if (file && file.size > 5 * 1024 * 1024) { setFailed(true); setMessage('请选择 5 MB 以内的 PDF。'); return }
    setBusy(true); setMessage(''); setPreview(null); setFailed(false)
    try {
      if (file) {
        const form = new FormData(); form.append('file', file)
        setPreview(await request<Preview>('/delivery-preview', { method: 'POST', body: form }))
      } else if (document) {
        setPreview(await request<Preview>(`/documents/${document.id}/delivery-preview`, {
          method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ revision: document.revision, layout }),
        }))
      }
    } catch (error) { setFailed(true); setMessage(error instanceof Error ? error.message : '无法生成投递预览') }
    finally { setBusy(false); if (upload.current) upload.current.value = '' }
  }
  async function activate() {
    if (!preview) return
    setBusy(true); setMessage(''); setFailed(false)
    try {
      setCurrent(await request<Current>('/delivery-image', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ token: preview.token }) }))
      setCurrentError(''); setMessage(`已将“${preview.title}”设为 Boss 图片简历。此操作未启动投递。`); setPreview(null)
    } catch (error) { setFailed(true); setMessage(error instanceof Error ? error.message : '无法设置投递附件') }
    finally { setBusy(false) }
  }
  return <section className={`${styles.panel} ${styles.delivery}`} aria-label="投递附件">
    <div className={styles.sectionHeader}><div><h2>{fileOnly ? '交付成品 PDF' : '用于 Boss 投递'}</h2><p>{fileOnly ? '按原顺序将 PDF 页面合并为一张图片，保留原有版式。' : '使用上方相同的排版设置，生成 Boss 图片简历。'}</p></div></div>
    <div className={styles.currentAttachment} aria-label="当前 Boss 附件">
      <span className={styles.eyebrow}>当前 Boss 附件</span>
      {currentError ? <><p className={styles.hint} role="alert">{currentError}</p><Button size="sm" variant="ghost" onClick={loadCurrent}>重新读取</Button></>
        : current === null ? <HelpTip label="操作提示"><p>正在读取…</p></HelpTip> : current.exists ? <>
          <strong>{current.title || current.fileName || '已上传图片'}</strong>
          <p className={styles.hint}>{current.source === 'DOCUMENT' ? `简历修订 ${current.revision}` : current.source === 'PDF' ? '来自成品 PDF' : '在 Boss 管理中上传，来源版本未记录'}{current.pages ? ` · ${current.pages} 页` : ''}</p>
          {current.updatedAt && <p className={styles.hint}>{new Date(current.updatedAt).toLocaleString('zh-CN', { hour12: false })}</p>}
          <a href={`${API_BASE}${current.previewUrl}?v=${current.updatedAt}`} className={styles.textLink} target="_blank" rel="noreferrer">查看当前图片</a>
        </> : <HelpTip label="操作提示"><p>尚未设置图片简历</p></HelpTip>}
    </div>
    {!preview && <div className={styles.actions}>
      {fileOnly ? <Button disabled={disabled || busy} onClick={() => upload.current?.click()}>选择成品 PDF</Button>
        : <Button variant="outline" disabled={disabled || busy || !document} onClick={() => void prepare()}>生成 Boss 附件预览</Button>}
    </div>}
    <input ref={upload} type="file" accept=".pdf,application/pdf" className="sr-only" aria-label="导入投递 PDF" tabIndex={-1} onChange={event => { const file = event.target.files?.[0]; if (file) void prepare(file) }} />
    <HelpTip label="附件格式">支持 5 MB 以内、1 至 4 页的未加密 PDF。预览后再确认替换。</HelpTip>{busy && <p className={styles.hint} role="status">正在处理附件，请稍候…</p>}
    {message && <p className={`${styles.notice} ${failed ? styles.error : ''}`} role={failed ? 'alert' : 'status'}>{message}</p>}
    {preview && <div className={styles.deliveryPreview} aria-label="Boss 投递图片预览">
      <div><h3>{preview.title}</h3><p className={styles.hint}>共 {preview.pages} 页。核对完整图片后再设置；原附件在确认前保留。</p></div>
      <a href={preview.image} download={`${preview.title.replace(/[\\/:*?"<>|]/g, '_')}.png`} aria-label="下载完整投递图片"><Image unoptimized src={preview.image} alt="将用于 Boss 投递的完整简历图片" width={preview.width} height={preview.height} /></a>
      <div className={styles.actions}><Button disabled={busy || disabled} onClick={() => void activate()}>设为 Boss 图片简历</Button><Button variant="ghost" disabled={busy} onClick={() => setPreview(null)}>取消</Button></div>
    </div>}
    <HelpTip label="投递设置">发送开关和投递任务在 <Link className={styles.textLink} href="/boss">Boss 管理</Link> 中设置。</HelpTip>
  </section>
}
