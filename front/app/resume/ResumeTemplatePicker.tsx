'use client'

import { useEffect, useState } from 'react'
import Image from 'next/image'
import { FileText, Maximize2 } from 'lucide-react'
import { BiCheck } from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import { templatePreviewImage, type ResumeTemplate } from './resume-layout'
import styles from './resume-templates.module.css'

function Thumbnail({ template }: { template: ResumeTemplate }) {
  const src = templatePreviewImage(template.id)
  return <div aria-hidden="true" className={`${styles.sheet}${template.group === '图片参考' ? ` ${styles.fullSheet}` : ''}`}>
    {src ? <Image className={styles.thumbnail} src={src} alt="" width={992} height={1403} unoptimized />
      : <FileText className={styles.thumbnailPlaceholder} size={28} />}
  </div>
}

type PickerProps = { active: boolean } & (
  { selected: string; disabled: boolean; onApply: (template: string) => void; onPreview?: never }
  | { onPreview: (template: ResumeTemplate) => void; selected?: never; disabled?: never; onApply?: never }
)

export default function ResumeTemplatePicker({ active, selected, disabled, onApply, onPreview }: PickerProps) {
  const [templates, setTemplates] = useState<ResumeTemplate[]>([])
  const [group, setGroup] = useState('全部')
  const [error, setError] = useState(false)
  const [loading, setLoading] = useState(true)
  const [attempt, setAttempt] = useState(0)
  const groups = ['全部', ...Array.from(new Set(templates.map(template => template.group)))]
  const shown = group === '全部' ? templates : templates.filter(template => template.group === group)
  useEffect(() => {
    if (!active) return
    const controller = new AbortController()
    fetch(`${API_BASE}/api/resumes/templates`, { cache: 'no-store', signal: controller.signal })
      .then(response => { if (!response.ok) throw new Error('模板加载失败'); return response.json() })
      .then(setTemplates).catch(() => { if (!controller.signal.aborted) setError(true) })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [active, attempt])
  return <div className={styles.inline}>
    {templates.length > 0 && <nav className={styles.filters} aria-label="按版式筛选">{groups.map(item => <button type="button" key={item} aria-pressed={item === group} onClick={() => setGroup(item)}>{item}</button>)}</nav>}
    {loading && <p role="status">正在加载模板…</p>}
    {error && <p role="alert">模板加载失败。 <Button type="button" size="sm" variant="outline" onClick={() => { setLoading(true); setError(false); setAttempt(value => value + 1) }}>重试</Button></p>}
    <div className={styles.grid} aria-label="简历模板">{shown.map(template => onPreview
      ? <button key={template.id} type="button" className={styles.option} aria-label={`预览 ${template.name}`} onClick={() => onPreview(template)}>
          <Thumbnail template={template} /><span className={styles.name}>{template.name}<Maximize2 size={15} aria-hidden="true" /></span>
        </button>
      : <label key={template.id} className={styles.option}>
          <input type="radio" name="resume-template-choice" value={template.id} checked={selected === template.id} disabled={disabled} onChange={() => onApply?.(template.id)} />
          <Thumbnail template={template} /><span className={styles.name}>{template.name}{selected === template.id && <BiCheck size={16} aria-hidden="true" />}</span>
        </label>)}</div>
  </div>
}
