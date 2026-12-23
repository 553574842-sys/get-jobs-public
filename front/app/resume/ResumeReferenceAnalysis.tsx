'use client'

import HelpTip from '@/components/ui/help-tip'

import Image from 'next/image'
import { useState } from 'react'
import { BiChevronRight } from 'react-icons/bi'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import workbench from './resume.module.css'
import styles from './resume-reference.module.css'

type TextStyle = { font: string | null; points: number | null; color: string | null }
type Section = { name: string; pages: number[]; headingStyles: TextStyle[]; bodyStyles: TextStyle[]; bodyLines: number; excerpt: string }
type Review = {
  layout: string; spacing: string; color: string; photo: string
  sections: { name: string; page: number | null; content: string; placement: string; typography: string; color: string }[]
  reusable: string[]
}
type Report = { format: string; facts: string[]; previews: string[]; palette: string[]; sections: Section[]; review: Review | null; notices: string[] }

function Color({ value }: { value: string }) {
  return <span className={styles.color}><span aria-hidden="true" style={{ backgroundColor: value }} />{value}</span>
}

function Typography({ values }: { values: TextStyle[] }) {
  if (!values.length) return <span className={workbench.hint}>未读取到样式</span>
  return <ul className={styles.typeList}>{values.map(({ font, points, color }, index) => <li key={index}>
    {font || '字体未声明'}
    {points != null && <span>{points} pt</span>}
    {color && <Color value={color} />}
  </li>)}</ul>
}

export default function ResumeReferenceAnalysis() {
  const [file, setFile] = useState<File | null>(null)
  const [report, setReport] = useState<Report | null>(null)
  const [page, setPage] = useState(0)
  const [busy, setBusy] = useState<'local' | 'gpt' | null>(null)
  const [error, setError] = useState('')
  const [copyStatus, setCopyStatus] = useState('')
  const review = report?.review

  async function inspect(useGpt: boolean) {
    if (!file || busy) return
    setError('')
    setCopyStatus('')
    setBusy(useGpt ? 'gpt' : 'local')
    try {
      const data = new FormData()
      data.set('file', file)
      data.set('useGpt', String(useGpt))
      const response = await fetch(`${API_BASE}/api/resumes/reference-analysis`, {
        method: 'POST', body: data, signal: AbortSignal.timeout(115_000),
      })
      const result = await response.json()
      if (!response.ok) throw new Error(result.message || '分析失败，请重试')
      setReport(result)
    } catch (failure) {
      setError(failure instanceof Error && failure.name !== 'TimeoutError' ? failure.message : '分析超时，请重试')
    } finally {
      setBusy(null)
    }
  }

  async function copyNotes() {
    if (!review) return
    const text = review.reusable.map(note => `• ${note}`).join('\n')
    const active = document.activeElement
    const selection = document.createElement('textarea')
    selection.value = text
    selection.className = 'sr-only'
    selection.readOnly = true
    document.body.append(selection)
    let copied = false
    try {
      selection.select()
      copied = document.execCommand('copy')
    } finally {
      selection.remove()
      if (active instanceof HTMLElement) active.focus({ preventScroll: true })
    }
    try {
      if (!copied) await navigator.clipboard.writeText(text)
      setCopyStatus('已复制')
    } catch {
      setCopyStatus('复制失败，可以直接选中笔记复制')
    }
  }

  return <>
    <form className={workbench.compactUpload} onSubmit={event => { event.preventDefault(); void inspect(false) }}>
      <div className={workbench.compactToolbar}>
        <label className="sr-only" htmlFor="reference-resume-file">上传参考简历</label>
        <input className={workbench.compactFile} id="reference-resume-file" type="file"
          accept=".pdf,.docx,.png,.jpg,.jpeg"  disabled={busy !== null} onChange={event => {
            const next = event.target.files?.[0] || null
            setReport(null)
            setPage(0)
            setCopyStatus('')
            if (next && (next.size === 0 || next.size > 5 * 1024 * 1024 || !/\.(pdf|docx|png|jpe?g)$/i.test(next.name))) {
              setFile(null)
              setError('请选择 5 MB 以内的 PDF、DOCX、PNG 或 JPG 文件')
              event.target.value = ''
              return
            }
            setFile(next)
            setError('')
          }} />
        <Button type="submit" disabled={!file || busy !== null}>{busy === 'local' ? '读取中…' : '分析文件'}</Button>
        {report && <Button type="button" variant="outline" disabled={!file || busy !== null} onClick={() => void inspect(true)}>{busy === 'gpt' ? '深入分析中…' : 'AI 深入分析'}</Button>}
      </div>
      <div className={workbench.compactNotes}>
        <HelpTip label="参考分析说明"><p>支持 PDF、DOCX、PNG、JPG，最大 5 MB。PDF 最多 6 页。默认在本机解析；AI 深入分析会发送页面和可读文字。</p></HelpTip>
      </div>
      {busy && <p className="sr-only" role="status">{busy === 'gpt' ? '正在分析栏目、排版和照片…' : '正在读取文件和样式…'}</p>}
      {error && <p className={`${workbench.reason} ${workbench.error}`} role="alert">{error}</p>}
    </form>

    {report && <div className={styles.results} aria-busy={busy !== null}>
      <section className={styles.preview} aria-labelledby="reference-preview-title">
        <header className={workbench.previewHeader}>
          <h2 id="reference-preview-title">原稿预览</h2>
          <span>{report.format}</span>
        </header>
        {report.previews.length > 0 ? <div className={workbench.pdfPages}>
          {report.previews.length > 1 && <div className={workbench.previewControls} aria-label="选择参考简历页码">
            {report.previews.map((_, index) => <Button key={index} type="button" size="sm" variant={page === index ? 'default' : 'outline'}
              aria-pressed={page === index} onClick={() => setPage(index)}>第 {index + 1} 页</Button>)}
          </div>}
          <Image className={styles.paper} unoptimized src={report.previews[page]} width={700} height={990} alt={`参考简历第 ${page + 1} 页`} />
        </div> : <HelpTip label="操作提示"><p>DOCX 可查看声明样式。另存为 PDF 后可预览原排版。</p></HelpTip>}
        {(report.facts.length > 0 || report.palette.length > 0) && <details className={`${styles.disclosure} ${styles.fileFacts}`}>
          <summary><BiChevronRight aria-hidden="true" />文件与颜色</summary>
          <ul>{report.facts.map(fact => <li key={fact}>{fact}</li>)}</ul>
          {report.palette.length > 0 && <>
            <h3>页面取色（近似）</h3>
            <div className={styles.palette}>{report.palette.map(color => <Color key={color} value={color} />)}</div>
          </>}
        </details>}
      </section>

      <section className={styles.analysis} aria-labelledby="reference-analysis-title">
        <header className={workbench.previewHeader}>
          <h2 id="reference-analysis-title">分析结果</h2>
          {review && <Button type="button" size="sm" variant="outline" onClick={() => void copyNotes()}>复制笔记</Button>}
        </header>
        {copyStatus && <p className={workbench.hint} role="status">{copyStatus}</p>}
        {!review && report.notices.length > 0 && <ul className={styles.notices}>{report.notices.map(notice => <li key={notice}>{notice}</li>)}</ul>}
        {review && <>
          <details className={styles.disclosure}>
            <summary><BiChevronRight aria-hidden="true" />版式概览</summary>
            <dl className={styles.fields}>
              <dt>分栏与对齐</dt><dd>{review.layout}</dd>
              <dt>留白与分割线</dt><dd>{review.spacing}</dd>
              <dt>配色</dt><dd>{review.color}</dd>
              <dt>照片</dt><dd>{review.photo}</dd>
            </dl>
            {report.notices.length > 0 && <ul className={styles.notices}>{report.notices.map(notice => <li key={notice}>{notice}</li>)}</ul>}
          </details>
          <h3 className={styles.groupTitle}>逐栏拆解</h3>
          {review.sections.map(({ name, page: sectionPage, content, placement, typography, color }, index) =>
            <details className={styles.disclosure} name="reference-sections" key={index}>
              <summary>
                <BiChevronRight aria-hidden="true" />{name}
                {sectionPage !== null && report.previews.length > 1 && <span className={styles.pageLabel}>第 {sectionPage} 页</span>}
              </summary>
              <dl className={styles.fields}>
                <dt>内容写法</dt><dd>{content}</dd>
                <dt>位置</dt><dd>{placement}</dd>
                <dt>字体字号</dt><dd>{typography}</dd>
                <dt>颜色</dt><dd>{color}</dd>
              </dl>
              {sectionPage !== null && report.previews.length > 1 && <button className={workbench.textLink} type="button"
                onClick={() => setPage(sectionPage - 1)}>查看第 {sectionPage} 页</button>}
            </details>
          )}
          <details className={styles.disclosure}>
            <summary><BiChevronRight aria-hidden="true" />可复用排版笔记</summary>
            <ul className={styles.notices}>{review.reusable.map((note, index) => <li key={index}>{note}</li>)}</ul>
          </details>
        </>}
        {report.sections.length > 0 ? <details className={styles.disclosure} key={review ? 'gpt' : 'local'} >
          <summary><BiChevronRight aria-hidden="true" />{report.format === 'DOCX' ? 'Word 声明的栏目与样式' : 'PDF 文字层的栏目与样式'}</summary>
          {report.sections.map((section, index) => <article className={styles.section} key={index}>
            <div className={styles.sectionHeading}>
              <h3>{section.name}</h3>
              {section.pages.length > 0 && <span className={workbench.hint}>第 {section.pages.join('、')} 页</span>}
            </div>
            <dl className={styles.fields}>
              {section.headingStyles.length > 0 && <><dt>标题</dt><dd><Typography values={section.headingStyles} /></dd></>}
              {section.bodyLines > 0 && <><dt>正文</dt><dd><Typography values={section.bodyStyles} /></dd></>}
            </dl>
            {section.excerpt && <details className={workbench.evidence}><summary>原文摘录</summary><blockquote>{section.excerpt}</blockquote></details>}
          </article>)}
        </details> : !review && <HelpTip label="操作提示"><p>选择「用 GPT 分析」查看图片里的栏目、字体层级和照片布局。</p></HelpTip>}
      </section>
    </div>}
  </>
}
