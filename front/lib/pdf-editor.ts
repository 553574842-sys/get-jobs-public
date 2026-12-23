import type { WrappedPdfiumModule } from '@embedpdf/pdfium'
import { publicPath } from './api'

export type PdfDraft = { name: string; original: Uint8Array; edited: Uint8Array; updatedAt: number; page: number }
async function draftDatabase() {
  return new Promise<IDBDatabase>((resolve, reject) => {
    const request = indexedDB.open('getjobs.pdf-editor.v1', 1)
    request.onupgradeneeded = () => request.result.createObjectStore('drafts')
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(new Error('无法打开本机暂存空间。'))
  })
}
export async function pdfDraft(value?: PdfDraft): Promise<PdfDraft | undefined> {
  const encode = (bytes: Uint8Array) => {
    let binary = ''
    for (let i = 0; i < bytes.length; i += 8192) binary += String.fromCharCode(...bytes.subarray(i, i + 8192))
    return btoa(binary)
  }
  const decode = (encoded: string) => Uint8Array.from(atob(encoded), character => character.charCodeAt(0))
  // Desktop persistence is independent of the UI server's changing port.
  // Browser deployments without this endpoint use IndexedDB below.
  const response = await fetch(publicPath('/api/pdf-editor/draft'), value ? {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ...value, original: encode(value.original), edited: encode(value.edited) }),
    signal: AbortSignal.timeout(8000),
  } : { cache: 'no-store', signal: AbortSignal.timeout(3000) }).catch(() => undefined)
  if (response?.ok) {
    const result = await response.json()
    if (value && result.saved) return value
    if (!value && typeof result.name === 'string' && typeof result.original === 'string' && typeof result.edited === 'string') {
      return { ...result, original: decode(result.original), edited: decode(result.edited) }
    }
  } else if (response && response.status !== 404) throw new Error('本机暂存失败，请及时导出 PDF。')
  const database = await draftDatabase()
  try {
    return await new Promise((resolve, reject) => {
      const transaction = database.transaction('drafts', value ? 'readwrite' : 'readonly')
      const request = value ? transaction.objectStore('drafts').put(value, 'last') : transaction.objectStore('drafts').get('last')
      transaction.oncomplete = () => resolve(value ?? request.result)
      transaction.onerror = () => reject(new Error('本机暂存失败，请及时导出 PDF。'))
      transaction.onabort = () => reject(new Error('本机暂存失败，请及时导出 PDF。'))
    })
  } finally { database.close() }
}

// Object edits go back into PDFium's page tree. The canvas is only a view.
export type PdfItem = {
  id: string; kind: 'text' | 'line' | 'shape' | 'image' | 'group'
  x: number; y: number; width: number; height: number
  text: string; font: string; fontSize: number; color: string; lineWidth: number
}
export type PdfPage = { width: number; height: number }
type Handle = { pointer: number; width: number; height: number }
type Matrix = [number, number, number, number, number, number]
let enginePromise: Promise<WrappedPdfiumModule> | undefined

async function engine() {
  if (!enginePromise) enginePromise = import('@embedpdf/pdfium').then(async ({ init }) => {
    const runtime = await init({ locateFile: () => publicPath('/pdf-editor/pdfium.wasm') })
    runtime.PDFiumExt_Init()
    return runtime
  }).catch(error => { enginePromise = undefined; throw error })
  return enginePromise
}

export class PdfEditSession {
  private document = 0
  private buffer = 0
  private handles = new Map<number, Handle>()
  private fonts = new Map<string, { pointer: number; buffer: number }>()
  private past: Uint8Array[] = []
  private future: Uint8Array[] = []
  private changed = false
  readonly original: Uint8Array
  readonly name: string
  pages: PdfPage[] = []

  private constructor(private m: WrappedPdfiumModule, bytes: Uint8Array, name: string, original?: Uint8Array) {
    this.original = (original || bytes).slice(); this.name = name
    this.load(bytes)
    this.changed = Boolean(original && (bytes.length !== original.length || bytes.some((value, index) => value !== original[index])))
  }
  static async open(bytes: Uint8Array, name: string, original?: Uint8Array) {
    if (bytes.length > 25 * 1024 * 1024) throw new Error('请选择 25 MB 以内的 PDF。')
    if (!new TextDecoder().decode(bytes.slice(0, 1024)).includes('%PDF-')) throw new Error('文件不是有效的 PDF。')
    return new PdfEditSession(await engine(), bytes, name, original)
  }
  get canUndo() { return this.past.length > 0 }
  get canRedo() { return this.future.length > 0 }
  private allocate(size: number) { return this.m.pdfium.wasmExports.malloc(size) }
  private free(pointer: number) { this.m.pdfium.wasmExports.free(pointer) }
  private get memory() {
    return (this.m.pdfium.wasmExports as unknown as { memory: WebAssembly.Memory }).memory.buffer
  }
  private load(bytes: Uint8Array) {
    this.closeDocument()
    this.buffer = this.allocate(bytes.length)
    new Uint8Array(this.memory, this.buffer, bytes.length).set(bytes)
    this.document = this.m.FPDF_LoadMemDocument(this.buffer, bytes.length, '')
    if (!this.document) { this.closeDocument(); throw new Error('无法打开 PDF。请检查文件是否损坏或需要密码。') }
    if (this.m.FPDF_GetSignatureCount(this.document) > 0) {
      this.closeDocument(); throw new Error('这份 PDF 含数字签名，请使用未签名的原稿进行编辑。')
    }
    if ((this.m.FPDF_GetDocPermissions(this.document) & 8) === 0) {
      this.closeDocument(); throw new Error('这份 PDF 设置了编辑限制，请使用允许编辑的原稿。')
    }
    const count = this.m.FPDF_GetPageCount(this.document)
    if (!count || count > 30) { this.closeDocument(); throw new Error('请使用 1–30 页的 PDF。') }
    this.pages = Array.from({ length: count }, (_, index) => {
      const page = this.page(index)
      return { width: page.width, height: page.height }
    })
  }
  private closeDocument() {
    for (const page of this.handles.values()) this.m.FPDF_ClosePage(page.pointer)
    this.handles.clear()
    for (const font of this.fonts.values()) if (font.buffer) this.m.FPDFFont_Close(font.pointer)
    if (this.document) this.m.FPDF_CloseDocument(this.document)
    this.document = 0
    for (const font of this.fonts.values()) this.free(font.buffer)
    this.fonts.clear()
    if (this.buffer) this.free(this.buffer)
    this.buffer = 0
  }
  close() { this.closeDocument(); this.past = []; this.future = [] }
  private page(index: number) {
    let page = this.handles.get(index)
    if (!page) {
      const pointer = this.m.FPDF_LoadPage(this.document, index)
      if (!pointer) throw new Error(`无法读取第 ${index + 1} 页。`)
      page = { pointer, width: this.m.FPDF_GetPageWidthF(pointer), height: this.m.FPDF_GetPageHeightF(pointer) }
      this.handles.set(index, page)
    }
    return page
  }
  private text(object: number, textPage: number) {
    const length = this.m.FPDFTextObj_GetText(object, textPage, 0, 0)
    if (length < 2) return ''
    const buffer = this.allocate(length)
    try { this.m.FPDFTextObj_GetText(object, textPage, buffer, length); return this.m.pdfium.UTF16ToString(buffer) }
    finally { this.free(buffer) }
  }
  private matrix(object: number): Matrix {
    const buffer = this.allocate(24)
    try {
      if (!this.m.FPDFPageObj_GetMatrix(object, buffer)) throw new Error('无法读取对象位置。')
      return Array.from({ length: 6 }, (_, i) => this.m.pdfium.getValue(buffer + i * 4, 'float')) as Matrix
    } finally { this.free(buffer) }
  }
  private setMatrix(object: number, matrix: Matrix) {
    const buffer = this.allocate(24)
    try {
      matrix.forEach((value, i) => this.m.pdfium.setValue(buffer + i * 4, value, 'float'))
      if (!this.m.FPDFPageObj_SetMatrix(object, buffer)) throw new Error('无法更新对象位置。')
    } finally { this.free(buffer) }
  }
  private bounds(object: number) {
    const buffer = this.allocate(16)
    try {
      if (!this.m.FPDFPageObj_GetBounds(object, buffer, buffer + 4, buffer + 8, buffer + 12)) return null
      return [0, 4, 8, 12].map(offset => this.m.pdfium.getValue(buffer + offset, 'float')) as [number, number, number, number]
    } finally { this.free(buffer) }
  }
  private toView(page: Handle, x: number, y: number) {
    const buffer = this.allocate(8), precision = 16
    try {
      this.m.FPDF_PageToDevice(page.pointer, 0, 0, Math.round(page.width * precision), Math.round(page.height * precision), 0, x, y, buffer, buffer + 4)
      return [this.m.pdfium.getValue(buffer, 'i32') / precision, this.m.pdfium.getValue(buffer + 4, 'i32') / precision]
    } finally { this.free(buffer) }
  }
  private toPdf(page: Handle, x: number, y: number) {
    const buffer = this.allocate(16), precision = 16
    try {
      this.m.FPDF_DeviceToPage(page.pointer, 0, 0, Math.round(page.width * precision), Math.round(page.height * precision), 0, Math.round(x * precision), Math.round(y * precision), buffer, buffer + 8)
      return [this.m.pdfium.getValue(buffer, 'double'), this.m.pdfium.getValue(buffer + 8, 'double')]
    } finally { this.free(buffer) }
  }
  private color(object: number, stroke = false) {
    const buffer = this.allocate(16)
    try {
      const method = stroke ? this.m.FPDFPageObj_GetStrokeColor : this.m.FPDFPageObj_GetFillColor
      if (!method(object, buffer, buffer + 4, buffer + 8, buffer + 12)) return '#1d1d1f'
      return '#' + [0, 4, 8].map(offset => this.m.pdfium.getValue(buffer + offset, 'i32').toString(16).padStart(2, '0')).join('')
    } finally { this.free(buffer) }
  }
  items(index: number): PdfItem[] {
    const page = this.page(index), m = this.m, out: PdfItem[] = []
    const textPage = m.FPDFText_LoadPage(page.pointer), scratch = this.allocate(8)
    try {
      for (let i = 0; i < m.FPDFPage_CountObjects(page.pointer); i++) {
        const object = m.FPDFPage_GetObject(page.pointer, i), type = m.FPDFPageObj_GetType(object), raw = this.bounds(object)
        if (!raw || ![1, 2, 3, 5].includes(type)) continue
        const points = [[raw[0], raw[1]], [raw[2], raw[3]], [raw[0], raw[3]], [raw[2], raw[1]]].map(([x, y]) => this.toView(page, x, y))
        const x = Math.min(...points.map(p => p[0])), y = Math.min(...points.map(p => p[1]))
        const width = Math.max(...points.map(p => p[0])) - x, height = Math.max(...points.map(p => p[1])) - y
        const text = type === 1 ? this.text(object, textPage) : ''
        if (type === 1 && (!text.trim() || m.FPDFTextObj_GetTextRenderMode(object) === 3)) continue
        let font = '', fontSize = 0, lineWidth = 0
        if (type === 1) {
          m.FPDFTextObj_GetFontSize(object, scratch)
          const matrix = this.matrix(object)
          fontSize = this.m.pdfium.getValue(scratch, 'float') * Math.hypot(matrix[0], matrix[1])
          const face = m.FPDFTextObj_GetFont(object), length = m.FPDFFont_GetBaseFontName(face, 0, 0)
          if (length) { const b = this.allocate(length); try { m.FPDFFont_GetBaseFontName(face, b, length); font = m.pdfium.UTF8ToString(b).replace(/^[A-Z]{6}\+/, '') } finally { this.free(b) } }
        }
        let stroke = false
        if (type === 2) {
          m.FPDFPath_GetDrawMode(object, scratch, scratch + 4)
          stroke = m.pdfium.getValue(scratch + 4, 'i32') !== 0
          if (stroke && m.FPDFPageObj_GetStrokeWidth(object, scratch)) lineWidth = m.pdfium.getValue(scratch, 'float')
          else lineWidth = Math.min(width, height)
        }
        out.push({ id: String(object), kind: type === 1 ? 'text' : type === 3 ? 'image' : type === 5 ? 'group' : Math.min(width, height) < 4 ? 'line' : 'shape', x, y, width, height, text, font, fontSize, color: this.color(object, stroke), lineWidth })
      }
      return out
    } finally { this.free(scratch); m.FPDFText_ClosePage(textPage) }
  }
  render(index: number, canvas: HTMLCanvasElement, scale: number) {
    const page = this.page(index), m = this.m
    const width = Math.ceil(page.width * scale), height = Math.ceil(page.height * scale)
    if (width * height > 20_000_000) throw new Error('页面尺寸过大，请降低缩放比例。')
    const bitmap = m.FPDFBitmap_Create(width, height, 1)
    if (!bitmap) throw new Error('无法渲染页面，请降低缩放比例。')
    try {
      m.FPDFBitmap_FillRect(bitmap, 0, 0, width, height, 0xffffffff)
      m.FPDF_RenderPageBitmap(bitmap, page.pointer, 0, 0, width, height, 0, 0x01 | 0x10)
      const pointer = m.FPDFBitmap_GetBuffer(bitmap), stride = m.FPDFBitmap_GetStride(bitmap)
      const source = new Uint8Array(this.memory, pointer, stride * height), pixels = new Uint8ClampedArray(width * height * 4)
      for (let row = 0; row < height; row++) for (let col = 0; col < width; col++) {
        const s = row * stride + col * 4, d = (row * width + col) * 4
        pixels[d] = source[s + 2]; pixels[d + 1] = source[s + 1]; pixels[d + 2] = source[s]; pixels[d + 3] = source[s + 3]
      }
      canvas.width = width; canvas.height = height
      canvas.getContext('2d')?.putImageData(new ImageData(pixels, width, height), 0, 0)
    } finally { m.FPDFBitmap_Destroy(bitmap) }
  }
  bytes() {
    if (!this.changed) return this.original.slice()
    for (const page of this.handles.values()) if (!this.m.FPDFPage_GenerateContent(page.pointer)) throw new Error('PDF 修改未能写入，请撤销后重试。')
    const writer = this.m.PDFiumExt_OpenFileWriter()
    try {
      if (!this.m.PDFiumExt_SaveAsCopy(this.document, writer)) throw new Error('PDF 导出失败，当前编辑仍保留。')
      const size = this.m.PDFiumExt_GetFileWriterSize(writer), buffer = this.allocate(size)
      try { this.m.PDFiumExt_GetFileWriterData(writer, buffer, size); return new Uint8Array(this.memory, buffer, size).slice() }
      finally { this.free(buffer) }
    } finally { this.m.PDFiumExt_CloseFileWriter(writer) }
  }
  checkpoint() { return this.bytes() }
  commit(before: Uint8Array) {
    this.changed = true
    // Bound undo memory as well as operation count; large original photos are common.
    this.past.push(before); this.future = []
    while (this.past.length > 20 || this.past.length > 1 && this.past.reduce((sum, b) => sum + b.length, 0) > 80 * 1024 * 1024) this.past.shift()
  }
  async edit(action: () => void | Promise<void>) {
    const before = this.checkpoint()
    try { await action(); this.changed = true; this.bytes(); this.commit(before) }
    catch (error) { this.load(before); this.changed = true; throw error }
  }
  undo() { const previous = this.past.pop(); if (previous) { this.future.push(this.bytes()); this.load(previous); this.changed = true } }
  redo() { const next = this.future.pop(); if (next) { this.past.push(this.bytes()); this.load(next); this.changed = true } }
  restore(bytes: Uint8Array) { this.load(bytes); this.changed = true }
  move(index: number, ids: string[], dx: number, dy: number) {
    const page = this.page(index), start = this.toPdf(page, 0, 0), end = this.toPdf(page, dx, dy)
    for (const id of ids) {
      const object = Number(id)
      this.m.FPDFPageObj_Transform(object, 1, 0, 0, 1, end[0] - start[0], end[1] - start[1])
      this.m.FPDFPageObj_TransformClipPath(object, 1, 0, 0, 1, end[0] - start[0], end[1] - start[1])
    }
    this.changed = true
  }
  remove(index: number, ids: string[]) {
    const page = this.page(index)
    for (const id of ids) {
      if (!this.m.FPDFPage_RemoveObject(page.pointer, Number(id))) throw new Error('无法删除所选对象。')
      this.m.FPDFPageObj_Destroy(Number(id))
    }
  }
  resize(index: number, item: PdfItem, width: number, height: number) {
    if (width <= 0 || height <= 0) throw new Error('宽度和高度需要大于 0。')
    const object = Number(item.id), raw = this.bounds(object)
    if (!raw) throw new Error('无法调整该对象的尺寸。')
    const rotated = this.m.FPDFPage_GetRotation(this.page(index).pointer) % 2 !== 0
    const sx = rotated ? height / Math.max(item.height, .1) : width / Math.max(item.width, .1)
    const sy = rotated ? width / Math.max(item.width, .1) : height / Math.max(item.height, .1)
    this.m.FPDFPageObj_Transform(object, sx, 0, 0, sy, raw[0] * (1 - sx), raw[1] * (1 - sy))
    const next = this.items(index).find(i => i.id === item.id)
    if (next) this.move(index, [item.id], item.x - next.x, item.y - next.y)
  }
  paint(ids: string[], color: string, lineWidth?: number) {
    const rgb = [1, 3, 5].map(offset => parseInt(color.slice(offset, offset + 2), 16))
    for (const id of ids) {
      const object = Number(id)
      if (this.m.FPDFPageObj_GetType(object) === 2) {
        const buffer = this.allocate(8)
        try {
          this.m.FPDFPath_GetDrawMode(object, buffer, buffer + 4)
          const fill = this.m.pdfium.getValue(buffer, 'i32'), stroke = this.m.pdfium.getValue(buffer + 4, 'i32')
          if (fill) this.m.FPDFPageObj_SetFillColor(object, rgb[0], rgb[1], rgb[2], 255)
          if (stroke) {
            this.m.FPDFPageObj_SetStrokeColor(object, rgb[0], rgb[1], rgb[2], 255)
            if (lineWidth !== undefined) this.m.FPDFPageObj_SetStrokeWidth(object, lineWidth)
          } else if (lineWidth !== undefined && lineWidth > 0) {
            const bounds = this.bounds(object)
            if (bounds) {
              const w = bounds[2] - bounds[0], h = bounds[3] - bounds[1]
              if (Math.min(w, h) < 4 && Math.min(w, h) > .01) {
                const sx = w < h ? lineWidth / w : 1, sy = h <= w ? lineWidth / h : 1
                this.m.FPDFPageObj_Transform(object, sx, 0, 0, sy, bounds[0] * (1 - sx), bounds[1] * (1 - sy))
              }
            }
          }
        } finally { this.free(buffer) }
      } else this.m.FPDFPageObj_SetFillColor(object, rgb[0], rgb[1], rgb[2], 255)
    }
  }
  private setText(object: number, text: string) {
    const bytes = (text.length + 1) * 2, buffer = this.allocate(bytes)
    try { this.m.pdfium.stringToUTF16(text, buffer, bytes); return this.m.FPDFText_SetText(object, buffer) }
    finally { this.free(buffer) }
  }
  private async fallbackFont() {
    const existing = this.fonts.get('noto')
    if (existing) return existing.pointer
    for (const page of this.handles.values()) {
      for (let i = 0; i < this.m.FPDFPage_CountObjects(page.pointer); i++) {
        const object = this.m.FPDFPage_GetObject(page.pointer, i)
        if (this.m.FPDFPageObj_GetType(object) !== 1) continue
        const font = this.m.FPDFTextObj_GetFont(object), size = this.m.FPDFFont_GetBaseFontName(font, 0, 0)
        if (size > 0) {
          const buffer = this.allocate(size)
          try {
            this.m.FPDFFont_GetBaseFontName(font, buffer, size)
            const name = this.m.pdfium.UTF8ToString(buffer)
            if (name.includes('GetJobsSansSC') && !/^[A-Z]{6}\+/.test(name)) {
              this.fonts.set('noto', { pointer: font, buffer: 0 }); return font
            }
          } finally { this.free(buffer) }
        }
      }
    }
    const response = await fetch(publicPath('/pdf-editor/NotoSansSC-Regular.ttf'))
    if (!response.ok) throw new Error('中文字体未能载入，请重新打开应用后重试。')
    const bytes = new Uint8Array(await response.arrayBuffer()), buffer = this.allocate(bytes.length)
    new Uint8Array(this.memory, buffer, bytes.length).set(bytes)
    const pointer = this.m.FPDFText_LoadFont(this.document, buffer, bytes.length, 2, true)
    if (!pointer) { this.free(buffer); throw new Error('中文字体无法加载。') }
    this.fonts.set('noto', { pointer, buffer }); return pointer
  }
  private verifiedText(object: number, page: number, text: string, size: number) {
    const textPage = this.m.FPDFText_LoadPage(page), bounds = this.bounds(object)
    try { return this.text(object, textPage) === text && !!bounds && Math.hypot(bounds[2] - bounds[0], bounds[3] - bounds[1]) >= text.replace(/\s/g, '').length * size * .12 }
    finally { this.m.FPDFText_ClosePage(textPage) }
  }
  private copyTextStyle(original: number, target: number) {
    const style = this.allocate(16)
    try {
      if (this.m.FPDFPageObj_GetFillColor(original, style, style + 4, style + 8, style + 12)) this.m.FPDFPageObj_SetFillColor(target, ...[0, 4, 8, 12].map(offset => this.m.pdfium.getValue(style + offset, 'i32')) as [number, number, number, number])
      if (this.m.FPDFPageObj_GetStrokeColor(original, style, style + 4, style + 8, style + 12)) this.m.FPDFPageObj_SetStrokeColor(target, ...[0, 4, 8, 12].map(offset => this.m.pdfium.getValue(style + offset, 'i32')) as [number, number, number, number])
      if (this.m.FPDFPageObj_GetStrokeWidth(original, style)) this.m.FPDFPageObj_SetStrokeWidth(target, this.m.pdfium.getValue(style, 'float'))
      this.m.FPDFTextObj_SetTextRenderMode(target, this.m.FPDFTextObj_GetTextRenderMode(original))
    } finally { this.free(style) }
  }
  async replaceText(index: number, item: PdfItem, text: string, size: number, fontChoice: 'original' | 'noto' = 'original') {
    if (!text.trim()) { this.remove(index, [item.id]); return false }
    if (text.includes('\n')) throw new Error('请逐行编辑。新增行可通过「添加文字」放置。')
    const page = this.page(index), original = Number(item.id), matrix = this.matrix(original)
    const rawSize = size / (Math.hypot(matrix[0], matrix[1]) || 1)
    let font = fontChoice === 'noto' ? await this.fallbackFont() : this.m.FPDFTextObj_GetFont(original), fallback = fontChoice === 'noto'
    let replacement = this.m.FPDFPageObj_CreateTextObj(this.document, font, rawSize)
    const tryObject = () => {
      this.setMatrix(replacement, matrix)
      if (!this.setText(replacement, text)) return false
      this.copyTextStyle(original, replacement)
      this.m.FPDFPage_InsertObject(page.pointer, replacement)
      return this.verifiedText(replacement, page.pointer, text, size)
    }
    if (!replacement) throw new Error('无法创建文字对象。')
    if (!tryObject()) {
      this.m.FPDFPage_RemoveObject(page.pointer, replacement); this.m.FPDFPageObj_Destroy(replacement)
      font = await this.fallbackFont(); fallback = true
      replacement = this.m.FPDFPageObj_CreateTextObj(this.document, font, rawSize)
      if (!replacement || !tryObject()) throw new Error('这段文字的字形无法可靠保存，请换用可编辑的原稿或其他文字。')
    }
    let at = 0
    while (at < this.m.FPDFPage_CountObjects(page.pointer) && this.m.FPDFPage_GetObject(page.pointer, at) !== original) at++
    this.m.FPDFPage_RemoveObject(page.pointer, replacement)
    if (!this.m.FPDFPage_InsertObjectAtIndex(page.pointer, replacement, at)) throw new Error('无法保留原文字的图层位置。')
    this.remove(index, [item.id])
    return fallback
  }
  async addText(index: number, text = '新增文字') {
    const font = await this.fallbackFont(), page = this.page(index)
    const object = this.m.FPDFPageObj_CreateTextObj(this.document, font, 12)
    if (!object || !this.setText(object, text)) throw new Error('无法添加文字。')
    const position = this.toPdf(page, 48, 64)
    this.m.FPDFPageObj_Transform(object, 1, 0, 0, 1, position[0], position[1])
    this.m.FPDFPage_InsertObject(page.pointer, object)
    return String(object)
  }
  addLine(index: number) {
    const page = this.page(index), a = this.toPdf(page, 48, 80), b = this.toPdf(page, 250, 80)
    const object = this.m.FPDFPageObj_CreateNewPath(a[0], a[1])
    this.m.FPDFPath_LineTo(object, b[0], b[1]); this.m.FPDFPath_SetDrawMode(object, 0, true)
    this.m.FPDFPageObj_SetStrokeWidth(object, .75); this.m.FPDFPageObj_SetStrokeColor(object, 29, 29, 31, 255)
    this.m.FPDFPage_InsertObject(page.pointer, object); return String(object)
  }
  async split(index: number, ids: string[]) {
    const page = this.page(index), m = this.m, textPage = m.FPDFText_LoadPage(page.pointer)
    const chars: { object: number; text: string; x: number; y: number }[] = [], buffer = this.allocate(16)
    try {
      const wanted = new Set(ids.map(Number))
      for (let i = 0; i < m.FPDFText_CountChars(textPage); i++) {
        const object = m.FPDFText_GetTextObject(textPage, i), code = m.FPDFText_GetUnicode(textPage, i)
        if (!wanted.has(object) || !code || m.FPDFText_IsGenerated(textPage, i) === 1) continue
        if (!m.FPDFText_GetCharOrigin(textPage, i, buffer, buffer + 8)) throw new Error('无法读取逐字位置。')
        chars.push({ object, text: String.fromCodePoint(code), x: m.pdfium.getValue(buffer, 'double'), y: m.pdfium.getValue(buffer + 8, 'double') })
      }
    } finally { this.free(buffer); m.FPDFText_ClosePage(textPage) }
    const selected = this.items(index).filter(item => ids.includes(item.id) && item.kind === 'text')
    if (!selected.length) throw new Error('请先选择需要拆分的文字。')
    for (const item of selected) {
      const object = Number(item.id), matrix = this.matrix(object), face = m.FPDFTextObj_GetFont(object)
      const characters = chars.filter(char => char.object === object)
      if (characters.map(char => char.text).join('') !== item.text) throw new Error('原稿的字形映射不完整，无法无损逐字拆分。')
      let at = 0
      while (at < m.FPDFPage_CountObjects(page.pointer) && m.FPDFPage_GetObject(page.pointer, at) !== object) at++
      const parts: number[] = []
      for (const char of characters) {
        if (!char.text.trim()) continue
        const part = m.FPDFPageObj_CreateTextObj(this.document, face, item.fontSize / (Math.hypot(matrix[0], matrix[1]) || 1))
        if (!part) throw new Error('无法拆分该字体。')
        this.setMatrix(part, [matrix[0], matrix[1], matrix[2], matrix[3], char.x, char.y])
        this.setText(part, char.text)
        this.copyTextStyle(object, part)
        m.FPDFPage_InsertObject(page.pointer, part)
        if (!this.verifiedText(part, page.pointer, char.text, item.fontSize)) throw new Error('该字体无法可靠拆分，已保留原稿。')
        parts.push(part)
      }
      this.remove(index, [item.id])
      for (const part of parts) {
        if (!m.FPDFPage_RemoveObject(page.pointer, part) || !m.FPDFPage_InsertObjectAtIndex(page.pointer, part, at++)) throw new Error('无法保留原稿的文字顺序。')
      }
    }
  }
}
