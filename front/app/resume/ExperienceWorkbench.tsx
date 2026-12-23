'use client'

import { useEffect, useRef, useState } from 'react'
import Link from 'next/link'
import { ArrowRight, Download, Search, FileText, RefreshCw } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { API_BASE, publicPath } from '@/lib/api'
import type { ResumeDocument } from '@/lib/workspace'
import HelpTip from '@/components/ui/help-tip'
import RolePicker from './RolePicker'

type Profile = { role: string; jobs: { id: number; title: string; company: string; url: string; platform: string; requirements: string[] }[]; abilities: { name: string; description: string; sources: number[] }[]; notes: string }
type Result = { title: string; markdown: string; context: string }
type ResearchJob = { state: 'running' | 'done' | 'failed'; report: string; message: string }
type Stored = { mode: 'jd' | 'role'; role: string; market: string; jd: string; experience: string; cases: string; profile: Profile | null; result: Result | null; report: string; researchId: string }
const key = 'getjobs.experience.workbench.v1'
const initial: Stored = { mode: 'jd', role: '', market: '', jd: '', experience: '', cases: '', profile: null, result: null, report: '', researchId: '' }
function safeUrl(value: string) { try { const url = new URL(value); return ['https:', 'http:'].includes(url.protocol) ? url.href : undefined } catch { return undefined } }
function download(name: string, blob: Blob) {
  const url = URL.createObjectURL(blob), link = document.createElement('a')
  link.href = url; link.download = name; link.click(); setTimeout(() => URL.revokeObjectURL(url), 10000)
}
async function experienceRequest(path: string, body?: unknown, timeout = 200000, signal?: AbortSignal) {
  const response = await fetch(`${API_BASE}/api/resumes/experience/${path}`, {
    method: body === undefined ? 'GET' : 'POST', cache: 'no-store',
    ...(body === undefined ? {} : { headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
    signal: signal ?? AbortSignal.timeout(timeout),
  })
  if (!response.ok) {
    const error = await response.json().catch(() => null)
    throw new Error(error?.message || `请求失败（${response.status}），请重试`)
  }
  return response
}

export default function ExperienceWorkbench({ sources, onSave, initialMaterial, researchOnly = false, onReference }:  { sources: ResumeDocument[]; onSave: (title: string, content: string) => Promise<void>; initialMaterial?: { id: string; title: string; content: string; target: string }; researchOnly?: boolean; onReference?: (value: string) => void }) {
  const [form, setForm] = useState<Stored>(initial)
  const [restored, setRestored] = useState(false)
  const [source, setSource] = useState('')
  const [busy, setBusy] = useState('')
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [storageError, setStorageError] = useState('')
  const [research, setResearch] = useState({ start: '', end: '', startMonth: '', endMonth: '', country: '', city: '', industry: '', subindustry: '', segment: '', companies: '', companySize: '', fortuneOnly: false })
  const [researchState, setResearchState] = useState('')
  const [pollAttempt, setPollAttempt] = useState(0)
  const initialInputs = useRef({ researchOnly, initialMaterial })
  const alive = useRef(true)
  const file = useRef<HTMLInputElement>(null)
  const sourceFiles = sources.filter(item => item.kind === 'MASTER')
  const context = JSON.stringify([form.mode, form.role, form.market, form.jd, form.experience, form.cases])
  const contextChanged = Boolean(form.result && form.result.context !== context)
  const target = form.mode === 'jd' ? form.jd.trim() : form.profile ? [
    `目标岗位：${form.profile.role}`, ...form.profile.abilities.map(item => `共通能力：${item.name}：${item.description}`),
    ...form.profile.jobs.map(job => `${job.company}｜${job.title}｜${job.requirements.join('；')}｜${job.url}`),
  ].join('\n') : ''
  function update(patch: Partial<Stored>) { setForm(current => ({ ...current, ...patch })) }

  useEffect(() => {
    alive.current = true
    const { researchOnly, initialMaterial } = initialInputs.current
    try {
      const stored = JSON.parse(localStorage.getItem(researchOnly ? key + '.research' : key) || 'null')
      if (stored && ['jd','role'].includes(stored.mode) && ['role','market','jd','experience','cases'].every(field => typeof stored[field] === 'string')) setForm({ ...initial, ...stored })
      else if (initialMaterial) setForm({ ...initial, experience: initialMaterial.content, role: initialMaterial.target.slice(0,120), jd: initialMaterial.target, mode: initialMaterial.target.includes('\n') ? 'jd' : 'role' })
    } catch { setStorageError('本地草稿无法读取，已保存的服务器资料仍可选用。') }
    setRestored(true)
    return () => { alive.current = false }
  }, [])
  useEffect(() => {
    if (!restored) return
    try { localStorage.setItem(researchOnly ? key + '.research' : key, JSON.stringify(form)) }
    catch { setStorageError('浏览器无法暂存，请下载已生成文本并及时保存资料。') }
  }, [form, restored, researchOnly])
  useEffect(() => {
    if (!form.researchId || !restored) return
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout>
    async function poll() {
      try {
        const response = await experienceRequest('research/jobs/' + encodeURIComponent(form.researchId), undefined, 15000, controller.signal)
        const job: ResearchJob = await response.json()
        if (controller.signal.aborted) return
        if (job.state === 'done') { update({ report: job.report, researchId: '' }); setResearchState('研究已完成，请查看报告及来源。') }
        else if (job.state === 'failed') { update({ researchId: '' }); setError(job.message || '企业研究失败，请重试'); setResearchState('') }
        else { setResearchState('正在研究并复核案例，离开后可回来继续读取。'); timer = setTimeout(poll, 2500) }
      } catch (error) {
        if (!controller.signal.aborted) { setError(error instanceof Error ? error.message : '研究状态读取失败，请重试'); setResearchState('状态读取中断，可继续读取当前任务。') }
      }
    }
    void poll()
    return () => { controller.abort(); clearTimeout(timer) }
  }, [form.researchId, restored, pollAttempt])

  async function run(name: string, action: () => Promise<void>) {
    if (busy) return
    setBusy(name); setError(''); setMessage('')
    try { await action() }
    catch (error) { if (alive.current) setError(error instanceof Error ? error.name === 'TimeoutError' ? '等待超时，请检查运行状态后重试。当前输入与已生成文本已保留。' : error.message : '操作失败，请重试') }
    finally { if (alive.current) setBusy('') }
  }
  async function buildProfile() {
    if (!form.role.trim()) { setError('请先选择或填写目标岗位。'); return }
    await run('profile', async () => {
      const response = await experienceRequest('role-profile', { role: form.role.trim(), market: form.market, seniority: '' }, 620000)
      const profile: Profile = await response.json()
      if (profile.jobs.length === 0) throw new Error('未找到有效的招聘样本，请补充地区或直接填写 JD。')
      update({ profile }); setMessage('岗位画像已生成，请核对样本与能力依据。')
    })
  }
  async function generate() {
    if (!target) { setError(form.mode === 'jd' ? '请填写完整岗位 JD。' : '请先生成并核对岗位画像。'); return }
    if (!form.experience.trim()) { setError('请填写实际经历，或从资料母版带入。'); return }
    await run('draft', async () => {
      const response = await experienceRequest('draft', { jd: target, experience: form.experience, cases: form.cases })
      const markdown = await response.text()
      if (!markdown.trim()) throw new Error('生成结果为空，请检查资料后重试。')
      update({ result: { title: form.role.trim() || form.profile?.role || '岗位简历', markdown, context } })
      setMessage('简历已生成。请核对正文、量化数据与核验底稿，再保存或导出。')
    })
  }
  async function startResearch() {
    if (!research.start || !research.end || !research.country.trim()) { setError('请补充就读起止年份与目标国家／地区。'); return }
    if (!form.role.trim() && !form.jd.trim()) { setError('请填写目标岗位或 JD。'); return }
    await run('research', async () => {
      const response = await experienceRequest('research/jobs', { ...research, role: form.role, jd: form.mode === 'jd' ? form.jd : '', companies: research.companies.split(/[、,，\n]/).map(item => item.trim()).filter(Boolean), jdImage: '' }, 15000)
      const result = await response.json(); update({ researchId: result.id }); setResearchState('研究任务已创建，正在读取进度…')
    })
  }
  async function exportPdf() {
    const result = form.result; if (!result) return
    await run('pdf', async () => {
      if (contextChanged) throw new Error('原始材料或岗位已变化，请重新生成后导出。')
      const response = await experienceRequest('pdf', { title: result.title, markdown: result.markdown, experience: form.experience })
      download(result.title.replace(/[\\/:*?"<>|]/g,'_')+'.pdf', await response.blob()); setMessage('PDF 已生成并下载。')
    })
  }

  return <div aria-label="AI 经历生成工作台">
    {!researchOnly && <><div className="web-page-heading"><div className="web-heading-help"><h1>AI 经历生成</h1><HelpTip label="AI 经历生成"><p>确定岗位，用实际经历生成简历，逐项保留个人贡献与量化依据。</p><a className="web-text-link" href={publicPath('/experience-legacy.html')} target="_blank" rel="noreferrer">打开兼容生成器 <ArrowRight size={14} /></a></HelpTip></div></div></>}
    {storageError && <p className="web-notice" role="alert">{storageError}</p>}
    {error && <p className="web-notice" role="alert">{error}</p>}
    {message && <p className="web-notice" role="status">{message}</p>}
    {busy && <p className="web-progress" role="status">{busy === 'profile' ? '正在检索招聘样本并归纳岗位要求…' : busy === 'draft' ? '正在生成与校验简历，请保留此页面…' : busy === 'pdf' ? '正在生成实际 PDF…' : busy === 'save' ? '正在保存资料…' : '正在提交企业研究…'}</p>}
    <div className="web-experience-main">{!researchOnly && <div><section className="web-panel">
      <div className="web-heading-help"><h2>确定目标岗位</h2><HelpTip label="岗位依据">已有具体 JD 时直接粘贴；按岗位方向准备时可选择分类与岗位，再检索招聘样本。按招聘平台目录选择分类和岗位，也可搜索或自定义。切换筛选条件会保留当前已选岗位。</HelpTip></div><div className="web-tabs" role="tablist" aria-label="岗位依据" style={{ marginTop: 20 }}>
        <button role="tab" aria-selected={form.mode === 'jd'} disabled={Boolean(busy)} onClick={() => update({ mode: 'jd' })}>已有具体 JD</button>
        <button role="tab" aria-selected={form.mode === 'role'} disabled={Boolean(busy)} onClick={() => update({ mode: 'role' })}>按岗位方向准备</button>
      </div>
      <RolePicker showHelp={false} value={form.role} disabled={Boolean(busy)} onChange={role => update({ role, profile: null })} />
      {form.mode === 'jd' ? <label className="web-field">岗位 JD<textarea aria-label="岗位 JD" rows={4} maxLength={12000} disabled={Boolean(busy)} value={form.jd} onChange={e => update({ jd: e.target.value })} placeholder="粘贴岗位职责和任职要求。" /></label> : <><label className="web-field">招聘地区<input maxLength={100} value={form.market} disabled={Boolean(busy)} onChange={e => update({ market: e.target.value, profile: null })} placeholder="如：北京 / 英国伦敦" /></label><Button disabled={Boolean(busy) || !form.role.trim()} onClick={buildProfile}><Search size={15} />检索并生成岗位画像</Button></>}
      {form.mode === 'role' && form.profile && <div className="web-block"><h3>样本共通能力</h3>{form.profile.abilities.map(item => <p className="web-helper" key={item.name}><strong>{item.name}</strong>：{item.description}（样本 {item.sources.join('、')}）</p>)}<details className="web-helper"><summary>查看 {form.profile.jobs.length} 个招聘样本与来源</summary>{form.profile.jobs.map(job => <p key={job.id}><a className="web-text-link" href={safeUrl(job.url)} target="_blank" rel="noreferrer">{job.id}. {job.company}｜{job.title} · {job.platform}</a></p>)}</details>{form.profile.notes && <p className="web-helper">{form.profile.notes}</p>}</div>}
    </section><section className="web-panel"><div className="web-heading-help"><h2>填写实际经历</h2><HelpTip label="填写实际经历"><p>至少两个独立项目，每项 3–4 条要点；百分比需有原始数据或明确分子分母。缺少依据时会提示补充。</p><p>围绕岗位组织能力；保留企业、岗位与项目抬头；四字能力标题；正文以动作开头；每个项目至少两条不同的百分比指标。</p><p>指标、职责与个人贡献需对应实际材料。缺口进入核验底稿，教育经历排在工作与项目之前。</p><Link className="web-text-link" href="/resume?area=research">公开案例与署名文本 <ArrowRight size={14}/></Link></HelpTip></div>
      <div className="web-actions" style={{ marginBottom: 15 }}><label className="web-field" style={{ flex: 1, margin: 0 }}>选择资料母版<select aria-label="选择资料母版" value={source} onChange={e=>setSource(e.target.value)} disabled={Boolean(busy)}><option value="">请选择</option>{sourceFiles.map(item=><option key={item.id} value={item.id}>{item.title}</option>)}</select></label><Button variant="outline" disabled={!source || Boolean(busy)} onClick={()=>{const selected=sourceFiles.find(item=>item.id===source);if(selected && (!form.experience || window.confirm('当前实际经历将替换为所选母版的内容，是否继续？')))update({experience:selected.content})}}>带入资料</Button></div>
      <label className="web-field">你的实际经历<textarea aria-label="你的实际经历" rows={9} value={form.experience} maxLength={16000} disabled={Boolean(busy)} onChange={e=>update({experience:e.target.value})} placeholder="保留项目名称、本人负责的工作、交付物、指标名称、基线和统计口径。" /></label>
      <details><summary className="web-helper">企业案例写法参考（可选）</summary><label className="web-field" style={{marginTop:12}}>已选案例及来源<textarea rows={5} maxLength={24000} value={form.cases} disabled={Boolean(busy)} onChange={e=>update({cases:e.target.value})}/></label><HelpTip label="案例写法参考">参考资料只用于有依据的工作表达，个人任职与结果以实际经历为准。</HelpTip></details>
      <div className="web-actions"><Button disabled={Boolean(busy) || Boolean(form.researchId)} onClick={generate}><FileText size={15}/>生成并校验简历</Button><Link href="/settings" className="web-text-link" style={{margin:0}}>模型与运行配置</Link></div>
    </section></div>}<aside>
      <section className="web-panel"><details open={researchOnly}><summary><strong>调研优秀企业案例</strong></summary><HelpTip label="企业研究">可选，按时间、地区和企业条件检索。</HelpTip><div className="web-form-grid" style={{marginTop:18}}>{[['start','就读起始年'],['end','就读结束年'],['country','目标国家／地区'],['city','目标城市'],['industry','行业'],['subindustry','细分行业'],['segment','产业链环节'],['companySize','企业规模']].map(([name,label])=><label className="web-field" key={name}>{label}<input maxLength={name==='start'||name==='end'?4:100} value={research[name as keyof typeof research] as string} disabled={Boolean(busy)||Boolean(form.researchId)} onChange={e=>setResearch(current=>({...current,[name]:e.target.value}))}/></label>)}</div><label className="web-field">指定企业<input value={research.companies} disabled={Boolean(busy)||Boolean(form.researchId)} onChange={e=>setResearch(current=>({...current,companies:e.target.value}))} placeholder="多家用逗号分隔"/></label><label className="web-helper"><input type="checkbox" checked={research.fortuneOnly} disabled={Boolean(busy)||Boolean(form.researchId)} onChange={e=>setResearch(current=>({...current,fortuneOnly:e.target.checked}))}/> 仅世界 500 强</label><div className="web-actions"><Button variant="outline" disabled={Boolean(busy)||Boolean(form.researchId)} onClick={startResearch}>开始企业调研</Button>{form.researchId&&<Button variant="ghost" onClick={()=>setPollAttempt(value=>value+1)}><RefreshCw size={14}/>继续读取进度</Button>}</div></details>
      {researchState&&<p className="web-helper" role="status">{researchState}</p>}{form.report&&<details className="web-block"><summary>研究报告与复核结果</summary><pre className="web-markdown" style={{maxHeight:440,overflow:'auto',marginTop:14}}>{form.report}</pre><div className="web-actions"><Button variant="outline" onClick={()=>download('企业案例研究.md',new Blob([form.report],{type:'text/markdown;charset=utf-8'}))}>下载报告</Button>{form.report.length<=24000&&<Button variant="outline" onClick={()=>{update({cases:form.report});onReference?.(form.report)}}>用作写法参考</Button>}</div></details>}
      <a className="web-text-link" href={publicPath('/references')} target="_blank" rel="noreferrer">完整研究面板（含 JD 截图） <ArrowRight size={14}/></a></section>
    </aside></div>
    {!researchOnly&&form.result&&<section className="web-panel web-block" aria-label="生成的简历与核验底稿"><div className="web-section-heading"><h2>{form.result.title} · 生成结果</h2><span className="web-tag">正文与核验底稿</span></div>{contextChanged&&<p className="web-notice" role="status">输入已变化，下面仍保留上一次生成结果。重新生成后才更新正文。</p>}<label className="web-field">核对并编辑生成文本<textarea aria-label="核对并编辑生成文本" rows={22} value={form.result.markdown} disabled={Boolean(busy)} onChange={e=>update({result:{...form.result!,markdown:e.target.value}})}/></label><div className="web-actions"><Button disabled={Boolean(busy)} onClick={()=>run('save',async()=>{const result=form.result!;if(contextChanged)throw new Error('原始材料或岗位已变化，请重新生成后保存。');const response=await experienceRequest('validate',{title:result.title,markdown:result.markdown,experience:form.experience});const validated=await response.json();await onSave(result.title,validated.content)})}>保存正文为新母版并排版 <ArrowRight size={15}/></Button><Button variant="outline" disabled={Boolean(busy)} onClick={exportPdf}><Download size={15}/>导出生成经历 PDF</Button><Button variant="outline" onClick={()=>download(form.result!.title+'.md',new Blob([form.result!.markdown],{type:'text/markdown;charset=utf-8'}))}>下载完整 Markdown</Button><Button variant="ghost" onClick={()=>file.current?.click()}>载入 Markdown</Button><input type="file" className="sr-only" ref={file} accept=".md,text/markdown" onChange={async e=>{const selected=e.target.files?.[0];if(!selected)return;if(selected.size>150000){setError('请选择 150 KB 以内的 Markdown。');return;}update({result:{...form.result!,markdown:await selected.text()}})}}/></div><HelpTip label="保存生成结果">保存正文会新建资料母版，核验底稿继续保留在完整 Markdown 中。此操作不启动投递。</HelpTip></section>}
  </div>
}
