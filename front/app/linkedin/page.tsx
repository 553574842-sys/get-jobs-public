'use client'

import { useEffect, useState } from 'react'
import { BiBriefcase, BiLinkExternal } from 'react-icons/bi'
import PageHeader from '../components/PageHeader'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import {workspaceRequest,type ResumeArtifact} from '@/lib/workspace'
import { apiUrl, publicPath } from '@/lib/api'
import styles from './linkedin.module.css'

type Settings = { keywords: string; location: string; dailyLimit: number; autoSubmit: boolean; answers: Record<string, string> }
type Question = { label: string; type: string; options: string[] }
type Status = { isRunning: boolean; isLoggedIn: boolean; phase: string; message: string; currentJobId: string; currentJobTitle: string; questions: Question[]; dailyDate: string; dailySuccessfulCount: number; dailyLimit: number; hasUnconfirmed: boolean; resume: { ready: boolean; name: string } }
type Application = { jobId: string; title: string; url: string; state: string; message: string; updatedAt: string }
type SourceProfile = { id:string; documentId:string; sourceRevision:number; revision:number; sourceCurrent:boolean; items:unknown[] }
type Answer = { question: string; answer: string }

const phases: Record<string, string> = { idle: '待开始', login: '登录中', searching: '搜索岗位', applying: '填写申请', questions: '等待补充答案', unsupported: '等待检查页面', review: '等待确认提交', submitting: '等待提交结果', paused: '已暂停', stopped: '已停止', blocked: '需要处理', completed: '本轮结束' }
const records: Record<string, string> = { submitted: '申请成功', submitting: '结果待核实', submit_unconfirmed: '结果待核实', not_submitted: '已核实未提交', external: '需手动申请', unsupported: '页面待检查', already_applied: '此前已申请', skipped: '已跳过' }
const normalize = (value: string) => value.normalize('NFKC').replace(/[＊*]/g, '').replace(/\s+/g, ' ').trim().toLowerCase()

async function request<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetch(apiUrl(`/api/linkedin${path}`), { cache: 'no-store', ...options })
  const data = await response.json()
  if (!response.ok) throw new Error(data.message || '请求失败，请稍后重试')
  return data
}

export default function LinkedInPage() {
  const [pdfs,setPdfs]=useState<ResumeArtifact[]>([])
  const [selectedPdf,setSelectedPdf]=useState('')
  const [sources,setSources]=useState<(SourceProfile & {title:string})[]>([])
  const [sourceId,setSourceId]=useState('')
  const [config, setConfig] = useState<Settings | null>(null)
  const [answers, setAnswers] = useState<Answer[]>([])
  const [status, setStatus] = useState<Status | null>(null)
  const [history, setHistory] = useState<Application[]>([])
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')

  useEffect(() => {
    let disposed = false
    let polling = false
    workspaceRequest<ResumeArtifact[]>('/api/resumes/artifacts').then(list=>{if(!disposed)setPdfs(list)}).catch(()=>{if(!disposed)setError('工作台 PDF 暂时不可用，可直接上传文件')})
    Promise.all([
      workspaceRequest<SourceProfile[]>('/api/resumes/profiles',{headers:{'X-GetJobs-Online-Experience':'1'}}),
      workspaceRequest<{documents:{id:string;title:string;revision:number}[]}>('/api/resumes'),
    ]).then(([profiles,{documents}])=>{
      if(!disposed)setSources(profiles.flatMap(p=>{
        const document=documents.find(d=>p.sourceCurrent&&d.id===p.documentId&&d.revision===p.sourceRevision)
        return document?[{...p,title:document.title}]:[]
      }))
    }).catch(()=>{if(!disposed)setError('暂时无法读取经历档案，可单独选择 PDF')})
    request<Settings>('/config').then(data => {
      if (!disposed) { setConfig(data); setAnswers(Object.entries(data.answers).map(([question, answer]) => ({ question, answer }))) }
    }).catch(e => { if (!disposed) setError(e.message) })
    const refresh = async () => {
      if (polling) return
      polling = true
      try {
        const [next, entries] = await Promise.all([request<Status>('/status'), request<Application[]>('/history')])
        if (!disposed) { setStatus(next); setHistory(entries) }
      } catch (e) { if (!disposed) setError(e instanceof Error ? e.message : '无法连接服务') }
      finally { polling = false }
    }
    refresh()
    const timer = setInterval(refresh, 2500)
    return () => { disposed = true; clearInterval(timer) }
  }, [])

  const perform = async (action: () => Promise<void>) => {
    setPending(true); setError(''); setNotice('')
    try { await action() } catch (e) { setError(e instanceof Error ? e.message : '操作失败') }
    finally { setPending(false) }
  }
  const save = async () => {
    if (!config) return
    const values: Record<string, string> = {}
    for (const row of answers) {
      if (!row.question.trim() && !row.answer.trim()) continue
      if (!row.question.trim() || !row.answer.trim()) throw new Error('请填写完整的问题与答案，或删除空行')
      const key = normalize(row.question)
      if (Object.hasOwn(values, key)) throw new Error('存在重复的问题，请合并后保存')
      values[key] = row.answer.trim()
    }
    const saved = await request<Settings>('/config', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ ...config, answers: values }) })
    setConfig(saved); setNotice('配置已保存')
  }
  const command = async (path: string, body?: object) => {
    const next = await request<Status>(path, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    setStatus(next)
  }
  const answerQuestion = (question: Question) => {
    if (answers.some(row => normalize(row.question) === normalize(question.label))) return
    setAnswers(rows => [...rows, { question: question.label, answer: '' }])
    document.getElementById('linkedin-answers')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
  const running = status?.isRunning ?? false
  const waiting = ['questions', 'unsupported', 'paused'].includes(status?.phase || '')
  const review = status?.phase === 'review'

  return <>
    <PageHeader icon={<BiBriefcase />} title="领英" subtitle="站内 Easy Apply 申请" actions={<Button className="app-button" disabled={pending || !config} onClick={() => perform(save)}>保存配置</Button>} />
    {error && <div className={`${styles.notice} ${styles.error}`} role="alert">{error}</div>}
    {notice && <div className={styles.notice} role="status">{notice}</div>}
    {!config || !status ? <p className={styles.hint}>正在读取领英配置…</p> : <>
      <section className={styles.panel} aria-labelledby="linkedin-task">
        <div className={styles.sectionHeader}>
          <div><h2 id="linkedin-task">投递任务</h2><p>只处理领英站内申请。需要跳转企业官网的岗位会跳过。</p></div>
          <span className={styles.badge}>{phases[status.phase] || status.phase}</span>
        </div>
        <div className={styles.statusRow}>
          <div><strong className={styles.count}>{status.dailySuccessfulCount}<span> / {status.dailyLimit}</span></strong><p className={styles.hint}>今日确认成功 · 北京时间 {status.dailyDate}</p></div>
          <p className={styles.loginState}>{status.isLoggedIn ? '领英已登录' : '领英尚未确认登录'}<br /><span>{status.resume.ready ? 'PDF 简历已准备' : '尚未上传 PDF 简历'}</span></p>
        </div>
        <p className={styles.message} role="status">{status.message}</p>
        {status.currentJobTitle && running && <a className={styles.jobLink} href={`https://www.linkedin.com/jobs/view/${status.currentJobId}/`} target="_blank" rel="noreferrer">{status.currentJobTitle}<BiLinkExternal aria-hidden="true" /></a>}
        {status.questions.length > 0 && <div className={styles.questions}>
          {status.questions.map((question, index) => <div key={`${question.label}-${index}`}>
            <p>{question.label}</p>
            {question.options.length > 0 && <p className={styles.hint}>可选答案：{question.options.join(' / ')}</p>}
            <button className={styles.textButton} onClick={() => answerQuestion(question)}>添加到已保存答案</button>
          </div>)}
          <p className={styles.hint}>请使用页面问题原文和准确答案。也可在浏览器手动填写，再点击继续。</p>
        </div>}
        <div className={styles.actions}>
          {!running && <><Button variant="outline" disabled={pending} onClick={() => perform(() => command('/login'))}>打开领英登录</Button><Button variant="outline" disabled={pending} onClick={() => perform(() => command('/login/check'))}>检查登录</Button><Button disabled={pending || status.hasUnconfirmed} onClick={() => perform(async () => { await save(); await command('/start') })}>开始投递</Button></>}
          {running && !waiting && !review && status.phase !== 'login' && <Button variant="outline" disabled={pending || status.phase === 'submitting'} onClick={() => perform(() => command('/pause'))}>暂停</Button>}
          {waiting && running && <Button disabled={pending} onClick={() => perform(async () => { await save(); await command('/resume') })}>保存答案并继续</Button>}
          {review && running && <Button disabled={pending} onClick={() => perform(() => command('/confirm', { jobId: status.currentJobId }))}>确认提交这一份</Button>}
          {running && (waiting || review) && <Button variant="outline" disabled={pending} onClick={() => perform(() => command('/skip'))}>跳过这一份</Button>}
          {running && <Button variant="outline" disabled={pending} onClick={() => perform(() => command('/stop'))}>停止任务</Button>}
        </div>
        {review && <p className={styles.hint}>提交后将发送给招聘方，请先检查浏览器中的申请内容。</p>}
      </section>

      <details className="flow-tool-section"><summary>投递条件与申请简历</summary>      <div className={styles.columns}>
        <section className={styles.panel} aria-labelledby="linkedin-search">
          <div className={styles.sectionHeader}><div><h2 id="linkedin-search">投递条件</h2><p>领英使用独立条件和额度，需手动开始。</p></div></div>
          <label className={styles.label} htmlFor="linkedin-keywords">岗位关键词</label>
          <Input id="linkedin-keywords" value={config.keywords} disabled={running || pending} placeholder="例如 AI Product Manager" onChange={e => setConfig({ ...config, keywords: e.target.value })} />
          <label className={styles.label} htmlFor="linkedin-location">地区</label>
          <Input id="linkedin-location" value={config.location} disabled={running || pending} placeholder="填写领英支持的城市或地区" onChange={e => setConfig({ ...config, location: e.target.value })} />
          <label className={styles.label} htmlFor="linkedin-limit">每日成功投递上限</label>
          <Input id="linkedin-limit" type="number" min={1} max={150} value={config.dailyLimit} disabled={running || pending} onChange={e => setConfig({ ...config, dailyLimit: Number(e.target.value) })} />
          <p className={styles.hint}>按北京时间累计，重启后保留。平台实际额度可能更低。</p>
          <label className={styles.checkLabel}><input type="checkbox" checked={config.autoSubmit} disabled={running || pending} onChange={e => setConfig({ ...config, autoSubmit: e.target.checked })} /><span>自动提交填写完整的申请</span></label>
          <p className={styles.hint}>{config.autoSubmit ? '完整表单会直接提交；缺失答案、安全验证或结果不明确时暂停。' : '每份申请填写完成后暂停，由你检查并确认提交。'}</p>
        </section>
        <section className={styles.panel} aria-labelledby="linkedin-resume">
          <div className={styles.sectionHeader}><div><h2 id="linkedin-resume">申请简历</h2><p>上传真实简历，供申请表使用。</p></div></div>
          {!!sources.length&&<details>
            <summary>从经历档案生成 PDF</summary>
            <select aria-label="选择经历档案" disabled={pending||running} value={sourceId} onChange={e=>setSourceId(e.target.value)}>
              <option value="">选择档案</option>
              {sources.map(p=><option value={p.id} key={p.id}>{p.title} · 修订 {p.revision} · {p.items.length} 条经历</option>)}
            </select>
            <p className={styles.hint}>沿用档案对应的简历正文和版式。仅为网站填表补充的信息不会改写 PDF。</p>
            <Button disabled={running||pending||!sourceId} onClick={()=>perform(async()=>{
              const profile=sources.find(p=>p.id===sourceId)
              if(!profile)return
              const current=await workspaceRequest<SourceProfile>('/api/resumes/profiles/'+encodeURIComponent(profile.id),{headers:{'X-GetJobs-Online-Experience':'1'}})
              if(!current.sourceCurrent||current.revision!==profile.revision)throw new Error('档案已变更，请刷新后重新选择')
              const pdf=await workspaceRequest<ResumeArtifact>('/api/resumes/documents/'+encodeURIComponent(profile.documentId)+'/artifact',{
                method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({revision:profile.sourceRevision})})
              setPdfs(old=>[pdf,...old.filter(p=>p.id!==pdf.id)])
              setSelectedPdf(pdf.id)
              setNotice(pdf.size>2*1024*1024||pdf.pages>20?'成品超过领英限制，请调整后重新生成':'PDF 已生成，请预览后选择使用')
            })}>生成并选择</Button>
          </details>}
          {pdfs.length>0&&<div className="web-field">
            <label htmlFor="linkedin-artifact">从简历工作台选择成品</label>
            <select disabled={pending||running} id="linkedin-artifact" value={selectedPdf} onChange={e=>setSelectedPdf(e.target.value)}>
              <option value="">选择 PDF</option>{pdfs.map(pdf=><option key={pdf.id} value={pdf.id} disabled={pdf.size>2*1024*1024||pdf.pages>20}>{pdf.title} · {pdf.pages} 页 · {pdf.sha256.slice(0,8)}</option>)}
            </select>
            {selectedPdf&&<a className="flow-link" href={apiUrl('/api/resumes/artifacts/'+encodeURIComponent(selectedPdf)+'/pdf')} target="_blank" rel="noreferrer">查看所选 PDF</a>}
            <Button disabled={pending||running||!selectedPdf||!!pdfs.find(p=>p.id===selectedPdf&&(p.size>2*1024*1024||p.pages>20))} onClick={()=>perform(async()=>{
              const pdf=pdfs.find(item=>item.id===selectedPdf)
              if(!pdf)return
              const response=await fetch(apiUrl('/api/resumes/artifacts/'+encodeURIComponent(pdf.id)+'/pdf'),{cache:'no-store'})
              if(!response.ok)throw new Error('无法读取所选 PDF')
              const bytes=await response.arrayBuffer()
              const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',bytes)),x=>x.toString(16).padStart(2,'0')).join('')
              if(digest!==pdf.sha256.toLowerCase())throw new Error('成品已变化，请重新选择')
              const form=new FormData()
              form.append('file',new Blob([bytes],{type:'application/pdf'}),'resume.pdf')
              await request('/resume-file',{method:'POST',body:form})
              setStatus(await request<Status>('/status'))
              setNotice('领英已使用 '+pdf.title+' · '+digest.slice(0,8))
            })}>使用此 PDF</Button>
          </div>}
          <label className={styles.upload} htmlFor="linkedin-file">{status.resume.ready ? '替换 PDF 简历' : '选择 PDF 简历'}</label>
          <input id="linkedin-file" type="file" accept="application/pdf,.pdf" disabled={running || pending} className={styles.file} onChange={e => {
            const file = e.target.files?.[0]; e.target.value = ''
            if (!file) return
            perform(async () => {
              if (file.size > 2 * 1024 * 1024) throw new Error('请选择 2 MB 以内的 PDF 简历')
              const form = new FormData(); form.append('file', file)
              await request('/resume-file', { method: 'POST', body: form })
              setStatus(await request<Status>('/status')); setNotice('领英申请简历已保存')
            })
          }} />
          <p className={styles.hint}>本模块支持 2 MB 以内、未加密的 PDF，最多 20 页。文件仅保存在本机。</p>
          <p className={styles.resumeState}>{status.resume.ready ? 'resume.pdf · 已准备' : '尚未选择简历'}</p>
          <a href={publicPath('/resume')} className={styles.textButton}>前往简历工作台</a>
          <p className={styles.hint}>登录信息、简历和答案保存在本机独立领英目录。请勿将个人数据目录发给他人。</p>
        </section>
      </div>

</details>
      <details className="flow-tool-section" open={status.questions.length > 0}><summary>申请问题与已保存答案</summary>      <section className={styles.panel} aria-labelledby="linkedin-answers">
        <div className={styles.sectionHeader}><div><h2 id="linkedin-answers">已保存答案</h2><p>按问题原文匹配。工作许可、签证、年限、薪资等问题只使用你填写的事实。</p></div><Button variant="outline" disabled={pending} onClick={() => setAnswers([...answers, { question: '', answer: '' }])}>添加答案</Button></div>
        {answers.length === 0 && <p className={styles.empty}>暂无答案。遇到未填写的问题时，任务会暂停并显示问题原文。</p>}
        {answers.map((row, index) => <div className={styles.answerRow} key={index}>
          <label><span>问题原文</span><Input value={row.question} disabled={pending} aria-label={`问题 ${index + 1}`} onChange={e => setAnswers(answers.map((item, i) => i === index ? { ...item, question: e.target.value } : item))} /></label>
          <label><span>真实答案</span><textarea rows={2} value={row.answer} disabled={pending} aria-label={`答案 ${index + 1}`} onChange={e => setAnswers(answers.map((item, i) => i === index ? { ...item, answer: e.target.value } : item))} /></label>
          <Button variant="outline" disabled={pending} aria-label={`删除答案 ${index + 1}`} onClick={() => setAnswers(answers.filter((_, i) => i !== index))}>删除</Button>
        </div>)}
        <p className={styles.hint}>选项类答案请填写页面选项原文；需要补充文件或无法识别的字段，可在浏览器手动处理。</p>
      </section>

</details>
      <details className="flow-tool-section" open={status.hasUnconfirmed}><summary>投递记录{status.hasUnconfirmed ? ' · 有结果待核实' : ''}</summary>      <section className={styles.panel} aria-labelledby="linkedin-history">
        <div className={styles.sectionHeader}><div><h2 id="linkedin-history">投递记录</h2><p>最近 100 条。仅确认发送成功的申请计入当日额度。</p></div></div>
        {status.hasUnconfirmed && <p className={styles.notice}>存在结果待核实的申请。请先在领英检查申请记录，再选择下方的核实结果。</p>}
        {history.length === 0 ? <p className={styles.empty}>开始投递后，记录会显示在这里。</p> : <ul className={styles.history}>
          {history.map(item => <li key={item.jobId}>
            <div><a href={item.url} target="_blank" rel="noreferrer">{item.title}<BiLinkExternal aria-hidden="true" /></a><p>{item.message}</p><time dateTime={item.updatedAt}>{new Date(item.updatedAt).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai', hour12: false })} · 北京时间</time></div>
            <div className={styles.recordState}><span>{records[item.state] || item.state}</span>
              {['submitting', 'submit_unconfirmed'].includes(item.state) && <div className={styles.actions}>
                <Button size="sm" variant="outline" disabled={pending || running} onClick={() => perform(async () => { await command(`/history/${item.jobId}/reconcile`, { submitted: true }); setHistory(await request<Application[]>('/history')) })}>已核实成功</Button>
                <Button size="sm" variant="outline" disabled={pending || running} onClick={() => perform(async () => { await command(`/history/${item.jobId}/reconcile`, { submitted: false }); setHistory(await request<Application[]>('/history')) })}>已核实未提交</Button>
              </div>}
            </div>
          </li>)}
        </ul>}
      </section>
</details>
    </>}
  </>
}
