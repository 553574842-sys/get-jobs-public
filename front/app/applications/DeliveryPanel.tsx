'use client'

import { useEffect, useRef, useState } from 'react'
import Link from 'next/link'
import Image from 'next/image'
import { useRouter } from 'next/navigation'
import SidePanel from '@/components/ui/side-panel'
import { Button } from '@/components/ui/button'
import HelpTip from '@/components/ui/help-tip'
import { API_BASE } from '@/lib/api'
import { platforms, workspaceRequest, type ResumeArtifact } from '@/lib/workspace'

type PlatformStatus = { isRunning?: boolean; running?: boolean; isLoggedIn?: boolean; phase?: string; message?: string; success?: boolean; status?: string; data?: PlatformStatus }
type ImagePreview = { artifactId: string; token: string; image: string; width: number; height: number; pages: number }
export type DeliveryReceipt = { id: string; platform: string; artifactId: string; artifactTitle: string; sha256: string; at: string; scope: string }
export const receiptKey = 'getjobs.delivery.receipts.v1'
const draftKey = 'getjobs.delivery.preparation.v1'
const scopeFields: Record<string,string> = { keywords:'关键词',keyword:'关键词',cityCode:'城市代码',city:'城市',location:'地区',locations:'地区',salary:'薪资',experience:'经验',degree:'学历',industry:'行业',scale:'规模',stage:'融资',jobType:'类型',dailySuccessLimit:'每日成功提交上限',dailyLimit:'每日上限',maxApplications:'申请上限',easyApplyOnly:'仅 Easy Apply',autoSubmit:'自动提交' }
function scopeOf(config: Record<string,unknown>) { return Object.entries(scopeFields).filter(([key]) => config[key] !== undefined && config[key] !== null && config[key] !== '').map(([key,label]) => `${label}：${typeof config[key] === 'object' ? JSON.stringify(config[key]) : String(config[key])}`).join('；') }
function scopeSummary(config: Record<string,unknown>) { const words = config.keywords || config.keyword; const place = config.location || config.locations || config.city; return [words ? '关键词：' + (Array.isArray(words) ? words.join('、') : String(words)) : '', place && !/^\d+$/.test(String(place)) ? '地区：' + String(place) : '', '其余沿用平台保存的筛选条件'].filter(Boolean).join('；') }
function configKey(config: Record<string,unknown>) { return JSON.stringify(Object.fromEntries(Object.entries(config).sort(([a],[b]) => a.localeCompare(b)))) }
export default function DeliveryPanel({ open, onClose, preferredPlatform, onStarted }: { open: boolean; onClose: () => void; preferredPlatform?: string; onStarted?: () => void }) {
  const router = useRouter(), upload = useRef<HTMLInputElement>(null)
  const [platform,setPlatform] = useState(preferredPlatform || 'boss'), [files,setFiles] = useState<ResumeArtifact[]>([]), [fileId,setFileId] = useState('')
  const [status,setStatus] = useState<PlatformStatus | null>(null), [config,setConfig] = useState<Record<string,unknown> | null>(null)
  const [preview,setPreview] = useState<ImagePreview | null>(null), [error,setError] = useState(''), [busy,setBusy] = useState(''), [attempt,setAttempt] = useState(0)
  const [initialized,setInitialized] = useState(false)
  const file = files.find(item => item.id === fileId)
  const bossImageEnabled = platform === 'boss' && Number(config?.sendImgResume) === 1
  const attachmentSupported = bossImageEnabled || platform === 'linkedin'
  useEffect(() => {
    if (!open) return
    try { const saved = JSON.parse(localStorage.getItem(draftKey) || 'null'); const incoming = sessionStorage.getItem('getjobs.delivery.artifact.v1'); if (!initialized) { if (saved?.fileId) setFileId(saved.fileId); if (!preferredPlatform && platforms.some(item => item.id === saved?.platform)) setPlatform(saved.platform) } if (incoming) { setFileId(incoming); sessionStorage.removeItem('getjobs.delivery.artifact.v1') } } catch { /* Explicit selection remains available. */ }
    if (preferredPlatform) setPlatform(preferredPlatform)
    setInitialized(true)
    const controller = new AbortController()
    workspaceRequest<ResumeArtifact[]>('/api/resumes/artifacts',{signal:controller.signal}).then(setFiles).catch(error => { if(!controller.signal.aborted)setError(error.message) })
    return () => controller.abort()
  // Restore once per opening, preserving the user's in-panel selection.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[open,preferredPlatform])
  useEffect(() => { if (!initialized) return; try { localStorage.setItem(draftKey,JSON.stringify({platform,fileId})) } catch { setError('投递准备无法暂存，请保持此页面。') } },[platform,fileId,initialized])
  useEffect(() => {
    if (!open) return
    const controller = new AbortController(); setStatus(null); setConfig(null)
    Promise.all([workspaceRequest<PlatformStatus>(`/api/${platform}/status`,{signal:controller.signal}), workspaceRequest<Record<string,unknown>>(`/api/${platform}/config`,{signal:controller.signal})]).then(([status,value]) => {
      if (!controller.signal.aborted) { setStatus(status.data || status); setConfig((value.config || value) as Record<string,unknown>) }
    }).catch(error => { if (!controller.signal.aborted) setError(error.message) })
    return () => controller.abort()
  },[open,platform,attempt])
  useEffect(() => {
    setPreview(null)
    if (!open || !bossImageEnabled || !fileId) return
    const controller = new AbortController()
    workspaceRequest<Omit<ImagePreview,'artifactId'>>(`/api/resumes/artifacts/${fileId}/delivery-preview`,{method:'POST',signal:controller.signal})
      .then(value => { if(!controller.signal.aborted)setPreview({...value,artifactId:fileId}) }).catch(error => { if(!controller.signal.aborted)setError(error.message) })
    return () => controller.abort()
  },[open,bossImageEnabled,fileId,attempt])
  async function uploadFile(file: File) {
    setBusy('上传成品'); setError('')
    try { const form = new FormData(); form.append('file',file); const saved = await workspaceRequest<ResumeArtifact>('/api/resumes/artifacts',{method:'POST',body:form}); setFiles(current=>[saved,...current]); setFileId(saved.id) }
    catch(error){setError(error instanceof Error?error.message:'上传失败，请重试。')}
    finally{setBusy('');if(upload.current)upload.current.value=''}
  }
  async function start() {
    if (!config || !status || busy) return
    if (attachmentSupported && !file) { setError('请选择本次使用的已确认成品。'); return }
    if (bossImageEnabled && (!preview || preview.artifactId !== fileId)) { setError('请等待当前成品的完整图片预览生成。'); return }
    setBusy('检查并启动'); setError('')
    let attachmentPrepared = false
    try {
      const freshStatus = await workspaceRequest<PlatformStatus>(`/api/${platform}/status`)
      const currentStatus = freshStatus.data || freshStatus
      if (currentStatus.isRunning || currentStatus.running) throw new Error('当前平台已有运行任务，请先处理进行中的任务；未替换附件。')
      const raw = await workspaceRequest<Record<string,unknown>>(`/api/${platform}/config`), freshConfig = (raw.config || raw) as Record<string,unknown>
      if (configKey(freshConfig) !== configKey(config)) { setConfig(freshConfig); throw new Error('平台条件已更新，请核对新范围后再开始。') }
      if (bossImageEnabled && preview && file) {
        await workspaceRequest('/api/resumes/delivery-image',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({token:preview.token})})
        attachmentPrepared = true
      } else if (platform === 'linkedin' && file) {
        const response = await fetch(`${API_BASE}/api/resumes/artifacts/${file.id}/pdf`,{cache:'no-store'})
        if(!response.ok)throw new Error('成品文件读取失败，未启动任务。')
        const form = new FormData();form.append('file',await response.blob(),file.title.replace(/\.pdf$/i,'')+'.pdf')
        await workspaceRequest('/api/linkedin/resume-file',{method:'POST',body:form});attachmentPrepared=true
      }
      const response = await workspaceRequest<PlatformStatus>(`/api/${platform}/start`,{method:'POST'})
      if(response.success === false || response.status === 'already_running' || response.status === 'running') throw new Error(response.message || '平台未接受新的启动请求，请核对现有任务。')
      try {
        const existing = JSON.parse(localStorage.getItem(receiptKey)||'[]')
        const receipt:DeliveryReceipt={id:crypto.randomUUID(),platform,artifactId:attachmentSupported?file?.id||'':'',artifactTitle:attachmentSupported?file?.title||'':'平台在线简历',sha256:attachmentSupported?file?.sha256||'':'',at:new Date().toISOString(),scope:scopeOf(config)||'平台已保存的搜索条件'}
        localStorage.setItem(receiptKey,JSON.stringify([receipt,...(Array.isArray(existing)?existing:[])].slice(0,100)))
      } catch { /* The platform already accepted the start; never retry it because local history failed. */ }
      onClose();onStarted?.();router.push('/applications')
    } catch(error){setError((attachmentPrepared?'附件已设置，任务未确认启动。':'')+(error instanceof Error?error.message:'启动失败，请核对平台状态。'));setAttempt(value=>value+1)}
    finally{setBusy('')}
  }
  const running = Boolean(status?.isRunning || status?.running)
  return <SidePanel open={open} title="准备投递" onClose={()=>{if(!busy)onClose()}} footer={<><span className="flow-muted">按所示平台条件执行</span><Button disabled={Boolean(busy)||!config||!status||running||attachmentSupported&&!file||bossImageEnabled&&preview?.artifactId!==fileId} onClick={()=>void start()}>{busy || '确认并开始'}</Button></>}>
    <label className="web-field">平台<select disabled={Boolean(busy)} value={platform} onChange={e=>setPlatform(e.target.value)}>{platforms.map(item=><option key={item.id} value={item.id}>{item.name}</option>)}</select></label>
    <div className="flow-list-head"><h3>实际执行范围</h3><HelpTip label="实际执行范围">现有引擎按平台保存的搜索条件发现岗位。此操作不表示仅投递岗位列表中当前查看的记录。</HelpTip></div>
    <p className="flow-scope">{config?scopeSummary(config):'正在读取实际条件…'}</p>{config&&<details className="flow-config-detail"><summary>完整筛选参数</summary><p className="flow-scope">{scopeOf(config)||'尚未配置具体条件，请打开平台工具核对。'}</p></details>}<Link className="flow-link" target="_blank" rel="noreferrer" href={'/'+platform}>查看或修改完整条件</Link>
    <hr className="web-divider" />
    <h3>实际简历</h3>{attachmentSupported?<><label className="web-field">已确认成品<select disabled={Boolean(busy)} value={fileId} onChange={e=>{setFileId(e.target.value);setError('')}}><option value="">选择成品</option>{files.map(item=><option key={item.id} value={item.id}>{item.title} · {item.pages} 页</option>)}</select></label>{file&&<div className="flow-attachment"><FileIcon/><div><strong>{file.title}</strong><p>{file.pages} 页</p><a href={`${API_BASE}/api/resumes/artifacts/${file.id}/pdf`} target="_blank" rel="noreferrer" className="flow-link">查看完整 PDF</a></div></div>}<div className="web-actions"><Button size="sm" variant="outline" disabled={Boolean(busy)} onClick={()=>upload.current?.click()}>上传成品 PDF</Button><Link href="/" className="flow-link">去准备简历</Link></div><input ref={upload} type="file" className="sr-only" accept=".pdf,application/pdf" aria-label="上传投递成品" onChange={e=>{if(e.target.files?.[0])void uploadFile(e.target.files[0])}} />
      {platform==='boss'&&file&&(preview?.artifactId===fileId?<details className="flow-subheading"><summary>将发送的完整图片 · {preview.pages} 页合并</summary><Image unoptimized src={preview.image} width={preview.width} height={preview.height} alt="本次 Boss 完整图片附件" className="flow-full-image" /></details>:<p className="flow-muted">{error ? '附件预览未完成，请处理提示后刷新。' : '正在准备当前成品的图片附件…'}</p>)}</>:<p className="flow-scope">{platform==='boss'?'图片附件已关闭，将沿用文字招呼与在线资料。':'此平台沿用账号在线简历，当前接口不支持将工作台 PDF 自动附加到申请。'}</p>}
    <hr className="web-divider" />{(!status || running || status.isLoggedIn !== true) && <><h3>本次待办</h3><p className="flow-scope">{!status?'正在检查平台…':running?'已有任务运行中，请在投递页处理。':status.isLoggedIn===false?'需要完成登录，再刷新检查。':status.isLoggedIn===true?'平台已登录。':'登录由平台在启动时核对。'}{status?.message&&' '+status.message}</p></>}<div className="web-actions"><Link href={'/'+platform} target="_blank" rel="noreferrer" className="flow-link">登录与平台管理</Link><Button variant="ghost" size="sm" disabled={Boolean(busy)} onClick={()=>setAttempt(value=>value+1)}>刷新条件与状态</Button></div>
    {platform==='linkedin'&&<p className="flow-muted">仅执行 Easy Apply。必答项或需确认提交时暂停，可在任务详情处理；外部网站申请不自动完成。</p>}
    {error&&<p className="web-notice flow-subheading" role="alert">{error}</p>}
  </SidePanel>
}
function FileIcon(){return <span className="flow-file-icon" aria-hidden="true">PDF</span>}
