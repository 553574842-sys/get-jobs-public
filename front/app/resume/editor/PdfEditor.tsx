'use client'

import { useCallback, useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react'
import { AlignCenter, AlignLeft, AlignRight, ArrowDownToLine, ArrowUpToLine, ChevronLeft, ChevronRight, Download, FileUp, Grip, Minus, MousePointer2, Plus, Redo2, RotateCcw, Scissors, Trash2, Type, Undo2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { PdfEditSession, pdfDraft, type PdfDraft, type PdfItem } from '@/lib/pdf-editor'
import { workspaceRequest, type ResumeArtifact } from '@/lib/workspace'
import { useRouter } from 'next/navigation'
import styles from './pdf-editor.module.css'

const MM = 72 / 25.4
const kinds = { text: '文字', line: '线条', shape: '形状', image: '图片', group: '原稿组合' }
const message = (error: unknown) => error instanceof Error ? error.message : '操作未完成，请重试。'
type Fields = { x: string; y: string; width: string; height: string; text: string; size: string; color: string; lineWidth: string; font: 'original' | 'noto' }
function fieldsFor(item: PdfItem): Fields {
  return { x: (item.x / MM).toFixed(1), y: (item.y / MM).toFixed(1), width: (item.width / MM).toFixed(1), height: (item.height / MM).toFixed(1), text: item.text, size: item.fontSize.toFixed(1), color: item.color, lineWidth: item.lineWidth.toFixed(2), font: 'original' }
}
type Gesture = { kind: 'move' | 'resize' | 'marquee'; startX: number; startY: number; x: number; y: number; ids: string[]; before?: Uint8Array; item?: PdfItem; base?: string[]; moved: boolean }

function Thumbnail({ session, index }: { session: PdfEditSession; index: number }) {
  const canvas = useRef<HTMLCanvasElement>(null)
  useEffect(() => {
    if (canvas.current) session.render(index, canvas.current, 110 / session.pages[index].width)
  }, [session, index])
  return <canvas ref={canvas} aria-hidden="true" />
}

export default function PdfEditor() {
  const router = useRouter()
  const sessionRef = useRef<PdfEditSession | null>(null)
  const canvas = useRef<HTMLCanvasElement>(null), stage = useRef<HTMLDivElement>(null), viewport = useRef<HTMLDivElement>(null), fileInput = useRef<HTMLInputElement>(null)
  const gesture = useRef<Gesture | null>(null), active = useRef(true), busyRef = useRef(false), saveRevision = useRef(0)
  const [session, setSession] = useState<PdfEditSession | null>(null)
  const [page, setPage] = useState(0), [items, setItems] = useState<PdfItem[]>([]), [selected, setSelected] = useState<string[]>([])
  const [zoom, setZoom] = useState(1), [revision, setRevision] = useState(0), [busy, setBusy] = useState('')
  const [notice, setNotice] = useState(''), [error, setError] = useState(''), [saved, setSaved] = useState('')
  const [draft, setDraft] = useState<PdfDraft>(), [fields, setFields] = useState<Fields | null>(null)
  const [inline, setInline] = useState(false), [marquee, setMarquee] = useState<{ x: number; y: number; width: number; height: number }>()
  const [outlines, setOutlines] = useState(false), [layerFilter, setLayerFilter] = useState('')
  const [fitWidth, setFitWidth] = useState(true)
  const selectedItems = items.filter(item => selected.includes(item.id)), single = selectedItems.length === 1 ? selectedItems[0] : undefined
  const dimensions = session?.pages[page]

  useEffect(() => {
    active.current = true
    pdfDraft().then(value => {
      if (!active.current) return
      if (value && new URL(window.location.href).searchParams.get('open') === 'prepared') {
        window.history.replaceState(window.history.state, '', '/resume/editor')
        void openFile(undefined, value)
      } else setDraft(value)
    }).catch(() => {})
    return () => {
      active.current = false
      const current = sessionRef.current
      if (current) {
        try { void pdfDraft({ name: current.name, original: current.original, edited: current.bytes(), updatedAt: Date.now(), page: 0 }).catch(() => {}) } catch {}
        current.close()
      }
      sessionRef.current = null
    }
  // Consume the initial handoff once; subsequent file changes are explicit.
  }, [])

  const draw = useCallback(() => {
    const current = sessionRef.current
    if (current && canvas.current) current.render(page, canvas.current, Math.min(2, window.devicePixelRatio || 1) * zoom)
  }, [page, zoom])
  const refresh = useCallback((keepSelection = true) => {
    const current = sessionRef.current
    if (!current) return
    setItems(current.items(page)); setRevision(value => value + 1)
    if (!keepSelection) { setSelected([]); setInline(false) }
  }, [page])

  useEffect(() => {
    if (!session) return
    try { draw(); setItems(session.items(page)); setSelected([]); setInline(false) }
    catch (e) { setError(message(e)) }
  }, [session, page, draw])
  useEffect(() => {
    if (!viewport.current || !session || !fitWidth) return
    const update = () => setZoom(Math.max(.3, Math.min(1.5, (viewport.current!.clientWidth - 56) / session.pages[page].width)))
    const observer = new ResizeObserver(update)
    observer.observe(viewport.current); update()
    return () => observer.disconnect()
  }, [session, fitWidth, page])
  useEffect(() => {
    setFields(single ? fieldsFor(single) : null)
  }, [single])
  useEffect(() => {
    if (!session || !revision) return
    setSaved('正在暂存…')
    const token = ++saveRevision.current
    const timer = setTimeout(() => {
      try {
        const edited = session.bytes()
        pdfDraft({ name: session.name, original: session.original, edited, updatedAt: Date.now(), page }).then(() => {
          if (active.current && token === saveRevision.current) setSaved('已暂存到本机')
        }).catch(e => { if (active.current && token === saveRevision.current) { setSaved('暂存失败，请导出'); setError(message(e)) } })
      } catch (e) { setError(message(e)); setSaved('暂存失败，请导出') }
    }, 400)
    return () => clearTimeout(timer)
  }, [session, revision, page])
  useEffect(() => {
    const protect = (event: BeforeUnloadEvent) => { if (sessionRef.current && (busyRef.current || saved === '正在暂存…')) event.preventDefault() }
    window.addEventListener('beforeunload', protect)
    return () => window.removeEventListener('beforeunload', protect)
  }, [saved])

  async function openFile(file?: File, restore?: PdfDraft) {
    if (busyRef.current || !file && !restore) return
    if (file && file.size > 25 * 1024 * 1024) { setError('请选择 25 MB 以内的 PDF。'); return }
    busyRef.current = true; setBusy('正在解析原稿…'); setError(''); setNotice('')
    let next: PdfEditSession | undefined
    try {
      const bytes = restore ? restore.edited : new Uint8Array(await file!.arrayBuffer())
      next = await PdfEditSession.open(bytes, restore?.name || file!.name, restore?.original)
      if (!active.current) { next.close(); return }
      const firstItems = next.items(0)
      sessionRef.current?.close(); sessionRef.current = next; setSession(next)
      setPage(Math.max(0, Math.min(restore?.page || 0, next.pages.length - 1))); setSelected([]); setItems(firstItems); setFields(null); setInline(false)
      setRevision(1); setDraft(undefined); setLayerFilter(''); setFitWidth(true); setZoom(1)
      setNotice(firstItems.some(item => item.kind === 'text') ? '原稿已打开。单击选择，拖动移动，双击文字修改。' : '这一页未检测到可编辑文字。图片和转曲文字可整体移动，扫描文字需要先进行 OCR。')
    } catch (e) { next?.close(); setError(message(e)) }
    finally { busyRef.current = false; setBusy(''); if (fileInput.current) fileInput.current.value = '' }
  }

  const run = useCallback(async (name: string, action: (current: PdfEditSession) => void | Promise<void>, keep = false) => {
    const current = sessionRef.current
    if (!current || busyRef.current) return
    busyRef.current = true; setBusy(name); setError(''); setNotice('')
    try { await current.edit(() => action(current)); refresh(keep); draw(); setNotice(name.replace('正在', '') + '完成。'); return true }
    catch (e) { refresh(false); draw(); setError(message(e)); return false }
    finally { busyRef.current = false; setBusy('') }
  }, [draw, refresh])
  const undo = useCallback((redo = false) => {
    const current = sessionRef.current
    if (!current || busyRef.current || !(redo ? current.canRedo : current.canUndo)) return
    try { if (redo) current.redo(); else current.undo(); refresh(false); draw(); setError(''); setNotice(redo ? '已重做。' : '已撤销。') }
    catch (e) { setError(message(e)) }
  }, [draw, refresh])
  useEffect(() => {
    const handle = (event: KeyboardEvent) => {
      if ((event.target as Element)?.closest('input, textarea, select, [contenteditable=true]') || busyRef.current || !sessionRef.current) return
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'z') { event.preventDefault(); undo(event.shiftKey); return }
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'y') { event.preventDefault(); undo(true); return }
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'a') { event.preventDefault(); setSelected(items.map(item => item.id)); return }
      if (event.key === 'Escape') { setSelected([]); setInline(false); return }
      if (!selected.length) return
      if (event.key === 'Delete' || event.key === 'Backspace') { event.preventDefault(); void run('正在删除', current => current.remove(page, selected)); return }
      const direction: Record<string, number[]> = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }
      if (direction[event.key]) {
        event.preventDefault(); const [x, y] = direction[event.key], distance = event.shiftKey ? 10 : 1
        void run('正在移动', current => current.move(page, selected, x * distance, y * distance), true)
      }
    }
    window.addEventListener('keydown', handle)
    return () => window.removeEventListener('keydown', handle)
  }, [items, selected, page, run, undo])

  function coordinates(event: { clientX: number; clientY: number }) {
    const rect = stage.current!.getBoundingClientRect()
    return { x: (event.clientX - rect.left) / zoom, y: (event.clientY - rect.top) / zoom }
  }
  function zoomTo(value: number) { setFitWidth(false); setZoom(value) }
  function pointerDown(event: ReactPointerEvent<HTMLDivElement>) {
    if (event.button !== 0 || busyRef.current || inline || !sessionRef.current) return
    const target = (event.target as HTMLElement).closest<HTMLElement>('[data-object]'), point = coordinates(event)
    const item = target ? items.find(item => item.id === target.dataset.object) : undefined
    const resize = (event.target as HTMLElement).dataset.resize !== undefined
    if (item) {
      let ids = selected.includes(item.id) ? selected : [item.id]
      if (event.shiftKey && !resize) {
        ids = selected.includes(item.id) ? selected.filter(id => id !== item.id) : [...selected, item.id]
        setSelected(ids)
        if (!ids.includes(item.id)) return
      } else setSelected(ids)
      gesture.current = { kind: resize ? 'resize' : 'move', startX: point.x, startY: point.y, x: point.x, y: point.y, ids, item, moved: false }
    } else {
      if (!event.shiftKey) setSelected([])
      gesture.current = { kind: 'marquee', startX: point.x, startY: point.y, x: point.x, y: point.y, ids: [], base: event.shiftKey ? selected : [], moved: false }
    }
    event.currentTarget.setPointerCapture(event.pointerId); event.preventDefault(); event.currentTarget.focus()
  }
  function pointerMove(event: ReactPointerEvent<HTMLDivElement>) {
    const drag = gesture.current, current = sessionRef.current
    if (!drag || !current) return
    const point = coordinates(event), dx = point.x - drag.x, dy = point.y - drag.y
    if (!drag.moved && Math.hypot(point.x - drag.startX, point.y - drag.startY) < 2 / zoom) return
    try {
      if (!drag.moved && drag.kind !== 'marquee') drag.before = current.checkpoint()
      drag.moved = true
      if (drag.kind === 'marquee') {
        const box = { x: Math.min(point.x, drag.startX), y: Math.min(point.y, drag.startY), width: Math.abs(point.x - drag.startX), height: Math.abs(point.y - drag.startY) }
        setMarquee(box)
        setSelected([...new Set([...(drag.base || []), ...items.filter(item => item.x < box.x + box.width && item.x + item.width > box.x && item.y < box.y + box.height && item.y + item.height > box.y).map(item => item.id)])])
      } else if (drag.kind === 'move') current.move(page, drag.ids, event.shiftKey && Math.abs(point.x - drag.startX) < Math.abs(point.y - drag.startY) ? 0 : dx, event.shiftKey && Math.abs(point.x - drag.startX) >= Math.abs(point.y - drag.startY) ? 0 : dy)
      else if (drag.item) {
        const item = current.items(page).find(item => item.id === drag.item!.id)
        if (item) {
          const width = Math.max(2, drag.item.width + point.x - drag.startX)
          let height = Math.max(2, drag.item.height + point.y - drag.startY)
          if (event.shiftKey || item.kind === 'image' || item.kind === 'text') { const ratio = drag.item.height / Math.max(drag.item.width, .1); height = width * ratio }
          current.resize(page, item, width, height)
        }
      }
      drag.x = point.x; drag.y = point.y
      if (drag.kind !== 'marquee') { setItems(current.items(page)); draw() }
    } catch (e) {
      if (drag.before) current.restore(drag.before)
      gesture.current = null; setMarquee(undefined); refresh(false); draw(); setError(message(e))
    }
  }
  function pointerUp(event: ReactPointerEvent<HTMLDivElement>, cancel = false) {
    const drag = gesture.current, current = sessionRef.current
    if (!drag || !current) return
    gesture.current = null; setMarquee(undefined)
    try {
      if (drag.before && drag.moved) {
        if (cancel) current.restore(drag.before)
        else { current.bytes(); current.commit(drag.before) }
        refresh(!cancel); draw()
      }
    } catch (e) { if (drag.before) current.restore(drag.before); refresh(false); draw(); setError(message(e)) }
    if (event.currentTarget.hasPointerCapture(event.pointerId)) event.currentTarget.releasePointerCapture(event.pointerId)
  }
  async function applyFields() {
    if (!single || !fields) return
    const next = { x: Number(fields.x) * MM, y: Number(fields.y) * MM, width: Number(fields.width) * MM, height: Number(fields.height) * MM }
    const size = Number(fields.size), lineWidth = Number(fields.lineWidth)
    if (!Object.values(next).every(Number.isFinite) || next.width <= 0 || next.height <= 0 || single.kind === 'text' && (!Number.isFinite(size) || size < 3 || size > 200) || !Number.isFinite(lineWidth) || lineWidth < 0 || lineWidth > 50) { setError('请输入有效的尺寸。字号范围为 3–200 pt。'); return }
    let usedFallback = false
    const success = await run('正在应用修改', async current => {
      if (Math.abs(next.width - single.width) > .2 || Math.abs(next.height - single.height) > .2) current.resize(page, single, next.width, next.height)
      const after = current.items(page).find(item => item.id === single.id)!
      const previous = fieldsFor(single)
      current.move(page, [single.id], fields.x === previous.x ? 0 : next.x - after.x, fields.y === previous.y ? 0 : next.y - after.y)
      if (fields.color !== single.color || Math.abs(lineWidth - single.lineWidth) > .02) current.paint([single.id], fields.color, lineWidth)
      if (single.kind === 'text' && (fields.text !== single.text || Math.abs(size - single.fontSize) > .05 || fields.font !== 'original')) {
        const item = current.items(page).find(item => item.id === single.id)!
        usedFallback = await current.replaceText(page, item, fields.text, size, fields.font)
      }
    })
    setInline(false)
    if (success && usedFallback) setNotice('修改已应用，当前文字使用内置中文字体。其他对象保留原样。')
  }
  function align(mode: 'left' | 'center' | 'right' | 'top' | 'bottom' | 'distribute') {
    if (selectedItems.length < 2) return
    void run('正在对齐', current => {
      const left = Math.min(...selectedItems.map(i => i.x)), right = Math.max(...selectedItems.map(i => i.x + i.width))
      const top = Math.min(...selectedItems.map(i => i.y)), bottom = Math.max(...selectedItems.map(i => i.y + i.height))
      const sorted = [...selectedItems].sort((a, b) => a.y - b.y)
      const gap = (bottom - top - sorted.reduce((sum, item) => sum + item.height, 0)) / (sorted.length - 1)
      let y = top
      for (const item of mode === 'distribute' ? sorted : selectedItems) {
        const dx = mode === 'left' ? left - item.x : mode === 'right' ? right - item.x - item.width : mode === 'center' ? (left + right - item.width) / 2 - item.x : 0
        const dy = mode === 'top' ? top - item.y : mode === 'bottom' ? bottom - item.y - item.height : mode === 'distribute' ? y - item.y : 0
        current.move(page, [item.id], dx, dy); y += item.height + gap
      }
    }, true)
  }
  async function exportPdf() {
    if (!sessionRef.current || busyRef.current) return
    const current = sessionRef.current
    try {
      const bytes = current.bytes(), url = URL.createObjectURL(new Blob([bytes as BlobPart], { type: 'application/pdf' }))
      const name = current.name.replace(/\.pdf$/i, '') + '-编辑版.pdf'
      const link = document.createElement('a'); link.href = url; link.download = name
      link.click(); setTimeout(() => URL.revokeObjectURL(url), 10_000); setError('')
      if (bytes.length > 5 * 1024 * 1024) { setNotice('PDF 已下载。文件超过简历库 5 MB 上限，原稿和本地编辑草稿继续保留。'); return }
      busyRef.current = true; setBusy('正在保存下载版本…')
      try {
        const form = new FormData(); form.append('file', new Blob([bytes as BlobPart], { type: 'application/pdf' }), name); form.append('source', 'EDITED')
        await workspaceRequest<ResumeArtifact>('/api/resumes/artifacts', { method: 'POST', body: form })
        setNotice('PDF 已下载，并保存到简历库。')
      } catch (error) { setNotice('PDF 已下载；保存到简历库未完成：' + message(error)) }
      finally { busyRef.current = false; setBusy('') }
    } catch (error) { setError(message(error)) }
  }

  async function saveArtifact() {
    if (!sessionRef.current || busyRef.current) return
    busyRef.current = true; setBusy('正在保存成品…'); setError('')
    try {
      const current = sessionRef.current, form = new FormData()
      form.append('file', new Blob([current.bytes() as BlobPart], { type: 'application/pdf' }), current.name.replace(/\.pdf$/i, '') + '-编辑版.pdf')
      form.append('source', 'EDITED')
      const artifact = await workspaceRequest<ResumeArtifact>('/api/resumes/artifacts', { method: 'POST', body: form })
      sessionStorage.setItem('getjobs.delivery.artifact.v1', artifact.id)
      router.push('/applications?prepare=1')
    } catch (error) { setError(message(error)) }
    finally { busyRef.current = false; setBusy('') }
  }
  const input = (key: keyof Fields, label: string, step = '.1') => fields && <label className={styles.field}>{label}<input type="number" step={step} value={fields[key]} disabled={Boolean(busy)} onChange={event => setFields({ ...fields, [key]: event.target.value })} /></label>
  const tool = (label: string, icon: React.ReactNode, action: () => void, disabled = false) => <button type="button" className={styles.iconButton} title={label} aria-label={label} disabled={disabled || Boolean(busy)} onClick={action}>{icon}</button>

  return <section className={styles.editor} aria-label="PDF 自由编辑工作台" aria-busy={Boolean(busy)}>
    <input type="file" accept="application/pdf,.pdf" ref={fileInput} className="sr-only" aria-label="打开原稿 PDF" tabIndex={-1} onChange={event => { if (event.target.files?.[0]) void openFile(event.target.files[0]) }} />
    <div className={styles.header}>
      <div className={styles.fileName}><MousePointer2 size={18} aria-hidden="true" /><div><h2>{session ? session.name : '从原稿开始'}</h2><span>{busy || (session ? saved || '文件在本机处理' : '上传 PDF，保留原有版式')}</span></div></div>
      <div className={styles.headerActions}>{session && <><Button variant="ghost" disabled={Boolean(busy)} onClick={() => fileInput.current?.click()}><FileUp size={15} aria-hidden="true" />打开其他 PDF</Button><Button variant="outline" disabled={Boolean(busy)} onClick={() => void saveArtifact()}>用于投递</Button><Button disabled={Boolean(busy)} onClick={() => void exportPdf()}><Download size={15} aria-hidden="true" />下载 PDF</Button></>}</div>
    </div>
    {error && <p className={styles.error} role="alert">{error}</p>}
    {notice && <p className={styles.notice} role="status">{notice}</p>}
    {!session ? <div className={styles.empty} onDragOver={event => event.preventDefault()} onDrop={event => { event.preventDefault(); if (event.dataTransfer.files[0]) void openFile(event.dataTransfer.files[0]) }}>
      <div className={styles.documentIcon}><MousePointer2 size={30} strokeWidth={1.5} aria-hidden="true" /></div>
      <h3>把简历变成可自由调整的画布</h3><p>拖入原稿 PDF，选择其中的文字、线条或照片，<br />移动位置、修改内容，再导出编辑版。</p>
      <Button disabled={Boolean(busy)} onClick={() => fileInput.current?.click()}>{busy || '选择原稿 PDF'}</Button><small>支持 25 MB 以内、最多 30 页的 PDF</small>
      {draft && <div className={styles.recovery}><span><strong>{draft.name}</strong><small>上次编辑 · {new Date(draft.updatedAt).toLocaleString('zh-CN')}</small></span><Button variant="outline" disabled={Boolean(busy)} onClick={() => openFile(undefined, draft)}>恢复上次编辑</Button></div>}
    </div> : <>
      <div className={styles.toolbar} role="toolbar" aria-label="画布工具">
        <div className={styles.toolGroup}>{tool('撤销（Ctrl+Z）', <Undo2 size={17} />, () => undo(), !session.canUndo)}{tool('重做（Ctrl+Shift+Z）', <Redo2 size={17} />, () => undo(true), !session.canRedo)}</div>
        <div className={styles.toolGroup}><button type="button" disabled={Boolean(busy)} onClick={() => run('正在添加文字', async current => { await current.addText(page) })}><Type size={16} aria-hidden="true" />添加文字</button><button type="button" disabled={Boolean(busy)} onClick={() => run('正在添加线条', current => { current.addLine(page) })}><Minus size={16} aria-hidden="true" />添加线条</button></div>
        <div className={styles.toolGroup}><button type="button" disabled={Boolean(busy) || !selectedItems.some(item => item.kind === 'text' && [...item.text].length > 1)} onClick={() => run('正在逐字拆分', current => current.split(page, selected))}><Scissors size={16} aria-hidden="true" />逐字拆分</button>{tool('删除所选对象', <Trash2 size={16} />, () => { void run('正在删除', current => current.remove(page, selected)) }, !selected.length)}</div>
        <label className={styles.outlines}><input type="checkbox" checked={outlines} onChange={event => setOutlines(event.target.checked)} />显示对象边界</label>
        <div className={styles.zoom}><button type="button" aria-pressed={fitWidth} onClick={() => setFitWidth(true)}>适合宽度</button>{tool('缩小', <Minus size={15} />, () => zoomTo(Math.max(.35, zoom - .1)))}<select aria-label="画布缩放" value={zoom.toFixed(2)} onChange={event => zoomTo(Number(event.target.value))}>{[...new Set([.5, .75, 1, 1.25, 1.5, 2, Number(zoom.toFixed(2))])].sort((a, b) => a - b).map(value => <option key={value} value={value.toFixed(2)}>{Math.round(value * 100)}%</option>)}</select>{tool('放大', <Plus size={15} />, () => zoomTo(Math.min(2, zoom + .1)))}</div>
      </div>
      <div className={styles.workspace}>
        <aside className={styles.pages} aria-label="PDF 页面"><div className={styles.sideHeading}>页面 <span>{session.pages.length}</span></div>{session.pages.map((_, index) => <button type="button" key={`${revision}-${index}`} disabled={Boolean(busy)} aria-label={`第 ${index + 1} 页`} aria-current={page === index ? 'page' : undefined} onClick={() => setPage(index)}><Thumbnail session={session} index={index} /><span>{index + 1}</span></button>)}</aside>
        <div className={styles.viewport} ref={viewport}>
          <div className={styles.paper} style={{ width: dimensions!.width * zoom, height: dimensions!.height * zoom }} ref={stage} tabIndex={0} aria-label="PDF 画布，拖动选择对象" onPointerDown={pointerDown} onPointerMove={pointerMove} onPointerUp={pointerUp} onPointerCancel={event => pointerUp(event, true)}>
            <canvas ref={canvas} className={styles.canvas} aria-label="原稿页面预览" />
            {items.map(item => <div key={item.id} data-object={item.id} data-kind={item.kind} aria-label={`${kinds[item.kind]}：${item.text || kinds[item.kind]}`} className={`${styles.object} ${selected.includes(item.id) ? styles.selected : ''} ${outlines ? styles.outlined : ''}`} style={{ left: item.x * zoom, top: item.y * zoom, width: Math.max(item.width * zoom, 5), height: Math.max(item.height * zoom, 5) }} onDoubleClick={() => { if (item.kind === 'text') { setSelected([item.id]); setFields(fieldsFor(item)); setInline(true) } }}>
              {single?.id === item.id && !inline && <span className={styles.resize} data-resize="" aria-hidden="true" />}
            </div>)}
            {inline && single?.kind === 'text' && fields && <textarea autoFocus aria-label="直接编辑选中文字" className={styles.inlineText} style={{ left: single.x * zoom, top: single.y * zoom, width: Math.max(single.width * zoom + 30, 120), minHeight: Math.max(single.height * zoom + 14, 36), fontSize: single.fontSize * zoom }} value={fields.text} onChange={event => setFields({ ...fields, text: event.target.value })} onKeyDown={event => { if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') { event.preventDefault(); void applyFields() } if (event.key === 'Escape') { setInline(false); setFields(fieldsFor(single)) } }} />}
            {marquee && <div className={styles.marquee} style={{ left: marquee.x * zoom, top: marquee.y * zoom, width: marquee.width * zoom, height: marquee.height * zoom }} />}
          </div>
        </div>
        <aside className={styles.inspector} aria-label="对象属性">
          <div className={styles.sideHeading}>{selectedItems.length ? single ? kinds[single.kind] : `已选择 ${selectedItems.length} 个对象` : '属性'}</div>
          {!selectedItems.length ? <div className={styles.selectionHelp}><MousePointer2 size={23} strokeWidth={1.5} aria-hidden="true" /><h3>选择一个对象</h3><p>单击文字、线条或照片查看属性。<br />拖动空白区域可框选多个对象。</p><details><summary>操作与快捷键</summary><dl><dt>多选</dt><dd>Shift + 单击</dd><dt>微调</dt><dd>方向键</dd><dt>大步移动</dt><dd>Shift + 方向键</dd><dt>修改文字</dt><dd>双击，Ctrl + Enter 应用</dd></dl></details></div> : single && fields ? <div className={styles.properties}>
            <details className={styles.precision}><summary>位置与尺寸</summary><div className={styles.fieldGrid}>{input('x', 'X (mm)')}{input('y', 'Y (mm)')}{input('width', '宽度 (mm)')}{input('height', '高度 (mm)')}</div></details>
            {single.kind === 'text' && <><h3>文字</h3><label className={styles.field}>内容<textarea aria-label="文字内容" value={fields.text} rows={5} maxLength={3000} onChange={event => setFields({ ...fields, text: event.target.value })} /></label><label className={styles.field}>字体<select value={fields.font} onChange={event => setFields({ ...fields, font: event.target.value as Fields['font'] })}><option value="original">保留原字体</option><option value="noto">内置中文字体</option></select></label><p className={styles.fontName}>{single.font || '原稿字体'}</p>{input('size', '字号 (pt)', '.5')}</>}
            {single.kind !== 'image' && single.kind !== 'group' && <><h3>外观</h3><label className={styles.colorField}>颜色<input aria-label="对象颜色" type="color" value={fields.color} onChange={event => setFields({ ...fields, color: event.target.value })} /><span>{fields.color.toUpperCase()}</span></label>{single.kind === 'line' && input('lineWidth', '线宽 (pt)', '.25')}</>}
            {single.kind === 'group' && <p className={styles.fontName}>此对象是原稿中的组合，当前可整体移动或缩放。</p>}
            <Button disabled={Boolean(busy)} onClick={applyFields}>应用修改</Button>
            <button className={styles.delete} disabled={Boolean(busy)} onClick={() => run('正在删除', current => current.remove(page, selected))}><Trash2 size={14} aria-hidden="true" />删除对象</button>
          </div> : <div className={styles.properties}><h3>对齐所选对象</h3><div className={styles.alignTools}>{tool('左对齐', <AlignLeft size={18} />, () => align('left'))}{tool('水平居中', <AlignCenter size={18} />, () => align('center'))}{tool('右对齐', <AlignRight size={18} />, () => align('right'))}{tool('顶端对齐', <ArrowUpToLine size={18} />, () => align('top'))}{tool('底端对齐', <ArrowDownToLine size={18} />, () => align('bottom'))}{tool('垂直等距分布', <Grip size={18} />, () => align('distribute'), selectedItems.length < 3)}</div><p className={styles.fontName}>仅调整当前选中的对象。</p></div>}
          <details className={styles.layers}><summary>当前页对象 <span>{items.length}</span></summary><input aria-label="查找页面对象" placeholder="查找文字或对象类型" value={layerFilter} onChange={event => setLayerFilter(event.target.value)} /><div className={styles.layerList}>{items.filter(item => (item.text || kinds[item.kind]).includes(layerFilter)).map(item => <button type="button" key={item.id} aria-pressed={selected.includes(item.id)} onClick={event => { setSelected(event.shiftKey ? [...new Set([...selected, item.id])] : [item.id]); setInline(false) }}><span>{kinds[item.kind]}</span>{item.text || `${Math.round(item.width / MM)} × ${Math.round(item.height / MM)} mm`}</button>)}</div></details>
        </aside>
      </div>
      <div className={styles.footer}><span>{items.length} 个对象 · {selected.length ? `已选择 ${selected.length} 个` : '自由编辑'}</span><div>{tool('上一页', <ChevronLeft size={15} />, () => setPage(value => value - 1), page === 0)}<span>第 {page + 1} / {session.pages.length} 页</span>{tool('下一页', <ChevronRight size={15} />, () => setPage(value => value + 1), page === session.pages.length - 1)}</div><button disabled={Boolean(busy)} onClick={() => run('正在恢复原稿', current => current.restore(current.original))}><RotateCcw size={14} aria-hidden="true" />恢复原稿</button></div>
    </>}
  </section>
}
