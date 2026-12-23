'use client'

import { useRef, useState } from 'react'
import { ArrowDown, ArrowUp, GripVertical } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { composeTimeline, entryId, entryText, entryTitle, invalidPeriod, isGenerated, readTimeline, selectedExperience, timelineKey, type TimelineEntry, type TimelineSource } from './experience-timeline'
import styles from './experience-timeline.module.css'

type ApplyTimeline = (content: string) => Promise<void>

export default function ExperienceTimeline({ sources, scope, onApply }: { sources: TimelineSource[]; scope: string; onApply: ApplyTimeline }) {
  const key = timelineKey(sources, scope)
  return <Timeline key={key} sources={sources} storageKey={key} onApply={onApply} />
}

function Timeline({ sources, storageKey, onApply }: { sources: TimelineSource[]; storageKey: string; onApply: ApplyTimeline }) {
  const [entries, setEntries] = useState(() => readTimeline(storageKey, sources))
  const [sourceIndex, setSourceIndex] = useState(0)
  const [target, setTarget] = useState(-1)
  const [feedback, setFeedback] = useState('')
  const [storageError, setStorageError] = useState(false)
  const [applying, setApplying] = useState(false)
  const [applyError, setApplyError] = useState('')
  const dragging = useRef<number | null>(null)
  const sourceField = useRef<HTMLTextAreaElement>(null)
  const source = sources[sourceIndex]

  function commit(next: TimelineEntry[]) {
    if (applying) return
    setApplyError('')
    setEntries(next)
    try {
      localStorage.setItem(storageKey, JSON.stringify(next))
      setStorageError(false)
    } catch { setStorageError(true) }
  }

  function move(from: number, to: number) {
    if (from === to || from < 0 || to < 0 || to >= entries.length || from >= entries.length) return
    const next = entries.slice()
    const [entry] = next.splice(from, 1)
    next.splice(to, 0, entry)
    commit(next)
    setFeedback(`${entryTitle(entryText(sources, entry))}已移到第 ${to + 1} 项。`)
  }

  function updateMonth(entry: TimelineEntry, field: 'start' | 'end', value: string) {
    commit(entries.map(item => item === entry ? { ...item, [field]: value } : item))
    setFeedback('')
  }

  function addSelection() {
    const field = sourceField.current
    const selection = field && selectedExperience(source.text, sourceIndex, field.selectionStart, field.selectionEnd)
    if (!selection) {
      setFeedback('请先选中需要加入的经历原文。')
      field?.focus()
      return
    }
    const overlaps = (item: TimelineEntry) => item.source === selection.source && item.from < selection.to && selection.from < item.to
    const index = entries.findIndex(overlaps)
    const next = entries.filter(item => !overlaps(item))
    next.splice(index < 0 ? next.length : index, 0, selection)
    commit(next)
    setFeedback(index < 0 ? '已加入选中的原文。' : '已用选中的原文更新重叠条目。')
  }

  async function copyTimeline() {
    const text = entries.map(entry => {
      const raw = entryText(sources, entry)
      const period = entry.start || entry.end ? `所选时间段 ${entry.start || '未设起始'} — ${entry.end || '未设结束'}\n` : ''
      const label = isGenerated(sources[entry.source], raw) ? '生成参考\n' : ''
      return label + period + raw
    }).join('\n\n')
    try { await navigator.clipboard.writeText(text); setFeedback('已按当前顺序复制经历和所选时间。') }
    catch { setFeedback('无法访问剪贴板，请在卡片内选取需要的文字。') }
  }

  async function applyTimeline() {
    if (applying) return
    setApplyError('')
    setApplying(true)
    try { await onApply(composeTimeline(sources, entries)) }
    catch (error) { setApplyError(error instanceof Error ? error.message : '无法保存排序版，请重试。') }
    finally { setApplying(false) }
  }

  const canApply = entries.length > 0 && !entries.some(invalidPeriod)
  return <div className={styles.timeline}>
    <p className="flow-muted">拖动或用上下箭头排序。保存并预览后，所选日期随新版导出，原简历逐字保留。</p>
    {entries.length > 0 && <div className="web-actions"><Button type="button" disabled={!canApply || applying} onClick={() => void applyTimeline()}>{applying ? '正在保存排序版…' : '保存并预览'}</Button><Button type="button" variant="outline" disabled={!canApply || applying} onClick={() => void copyTimeline()}>复制已排序经历</Button></div>}
    {applyError && <p className="web-notice" role="alert">{applyError}</p>}
    {entries.length ? <ol className={styles.list} aria-label="工作和实习经历">
      {entries.map((entry, index) => {
        const raw = entryText(sources, entry)
        const title = entryTitle(raw)
        const invalid = invalidPeriod(entry)
        return <li key={entryId(entry)} className={styles.card} data-drop={target === index || undefined}
          onDragOver={event => {
            if (dragging.current === null) return
            event.preventDefault()
            event.dataTransfer.dropEffect = 'move'
            setTarget(index)
          }} onDrop={event => {
            if (dragging.current === null) return
            event.preventDefault()
            move(dragging.current, index)
            dragging.current = null
            setTarget(-1)
          }}>
          <header className={styles.header}>
            <span className={styles.handle} draggable title="拖动排序" aria-hidden="true"
              onDragStart={event => { dragging.current = index; event.dataTransfer.effectAllowed = 'move'; event.dataTransfer.setData('text/plain', 'timeline-entry') }}
              onDragEnd={() => { dragging.current = null; setTarget(-1) }}><GripVertical size={19} /></span>
            <div className={styles.name}><strong>{title}</strong><span>{isGenerated(sources[entry.source], raw) ? '生成参考' : '简历原文'}</span></div>
            <div className={styles.controls}>
              <Button type="button" variant="ghost" size="icon" disabled={index === 0} aria-label={`上移第 ${index + 1} 项`} onClick={() => move(index, index - 1)}><ArrowUp size={16} aria-hidden="true" /></Button>
              <Button type="button" variant="ghost" size="icon" disabled={index === entries.length - 1} aria-label={`下移第 ${index + 1} 项`} onClick={() => move(index, index + 1)}><ArrowDown size={16} aria-hidden="true" /></Button>
            </div>
          </header>
          <div className={styles.months}>
            <label className="web-field">起始年月<input type="month" aria-label={`第 ${index + 1} 项起始年月`} min="1900-01" max="2099-12" value={entry.start} onChange={event => updateMonth(entry, 'start', event.target.value)} /></label>
            <label className="web-field">结束年月<input type="month" aria-label={`第 ${index + 1} 项结束年月`} min={entry.start || '1900-01'} max="2099-12" value={entry.end} aria-invalid={invalid || undefined} onChange={event => updateMonth(entry, 'end', event.target.value)} /></label>
          </div>
          {invalid && <p className="web-notice" role="alert">结束年月应在起始年月当月或之后。</p>}
          <details><summary>查看原文</summary><pre className={styles.original}>{raw}</pre>
            <button type="button" className="flow-link" onClick={() => { commit(entries.filter(item => item !== entry)); setFeedback('已移出时间轴，原文仍保留。') }}>从时间轴移出</button>
          </details>
        </li>
      })}
    </ol> : <p className="flow-muted">{source ? '尚无经历。可以从下方原文中选取一条加入。' : '上传简历或把生成的参考经历选入简历后，在这里整理。'}</p>}
    {source && <details className={styles.manual}>
      <summary>从原文添加或调整条目范围</summary>
      <p className="flow-muted">选中一段经历的标题和正文。选区与已有卡片重叠时，会更新对应的条目范围。</p>
      {sources.length > 1 && <label className="web-field">经历来源<select value={sourceIndex} onChange={event => setSourceIndex(Number(event.target.value))}>{sources.map((item, index) => <option key={index} value={index}>{item.label}</option>)}</select></label>}
      <textarea key={sourceIndex} ref={sourceField} className={styles.source} aria-label="用于选取经历的原文" readOnly rows={9} value={source.text} />
      <Button type="button" variant="outline" onClick={addSelection}>加入所选原文</Button>
    </details>}
    <p className="flow-muted" role="status">{feedback}</p>
    {storageError && <p className="web-notice" role="alert">浏览器暂存失败，请保存排序版后再离开。</p>}
  </div>
}
