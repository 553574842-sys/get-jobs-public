'use client'
import {useEffect,useState} from 'react'
import Link from 'next/link'
import {Button} from '@/components/ui/button'
import SidePanel from '@/components/ui/side-panel'
import {platforms,workspaceRequest,type ResumeDocument} from '@/lib/workspace'
import {sourceItems} from '@/app/resume/online-experience-source'

type Profile={id:string;documentId:string;revision:number;sourceRevision:number;sourceCurrent:boolean;items:{title:string;source?:{startLine:number;endLine:number};entry:{kind:string;name:string;role:string;start:string;end:string;degree?:string;major?:string;educationType?:string;simulated?:boolean}}[]}
type Part={platform:string;phase:string;message:string;syncTask:string|null;material:{resumeLabel:string}|null;deliveryTask:string|null;confirmed:number}
type Flow={id:string;createdAt:string;profileId:string;profileRevision:number;stage:string;criteriaRevision:number;platforms:Part[]}
type Attachment={platform:string;filename:string;sha256:string;status:string}
import { Filters,ReceiptList,emptyResults,type Rules,type Results } from './DeliveryReview'
const headers={'Content-Type':'application/json','X-GetJobs-Delivery':'1'}
const names:Record<string,string>={reserved:'正在启动',pending:'待核对',syncing:'填写中',synced:'已核对',needs_input:'待处理',login_required:'待登录',waiting_login:'待登录',starting:'排队中',queued:'排队中',running:'投递中',waiting:'等待下轮',stopped:'已停止',needs_review:'待核对',blocked:'待核对'}
const flowPlatforms = platforms.filter(p => ['boss','51job','zhilian','liepin'].includes(p.id))
const isFlowPlatform = (id:string) => flowPlatforms.some(p=>p.id===id)
export default function OneClickFlow({open,onClose}:{open:boolean;onClose:()=>void}){
  const [profiles,setProfiles]=useState<Profile[]>([]),[profileId,setProfileId]=useState(''),[selected,setSelected]=useState<string[]>([])
  const [documents,setDocuments]=useState<ResumeDocument[]>([])
  const [flow,setFlow]=useState<Flow|null>(null),[busy,setBusy]=useState(false),[error,setError]=useState('')
  const [history,setHistory]=useState<Flow[]>([])
  const [receipts,setReceipts]=useState<Results>(emptyResults)
  const [offset,setOffset]=useState(0),[rules,setRules]=useState<Rules>({}),[revision,refresh]=useState(0)
  const [attachments,setAttachments]=useState<Attachment[]>([])
  const [keyword,setKeyword]=useState(''),[city,setCity]=useState(''),[min,setMin]=useState(''),[max,setMax]=useState(''),[chosen,setChosen]=useState<string[]>([])
  useEffect(()=>{if(!open)return;let active=true
    Promise.all([
      workspaceRequest<Profile[]>('/api/resumes/profiles',{headers:{'X-GetJobs-Online-Experience':'1'}}),
      workspaceRequest<Flow[]>('/api/delivery/flows',{headers}),
      workspaceRequest<{criteria:{keywords:string[];city:string;minMonthly:number|null;maxMonthly:number|null}|null}>('/api/job-search/preferences',{headers:{'X-GetJobs-Preferences':'1'}}),
      Promise.all(flowPlatforms.map(async p=>{const s=await workspaceRequest<{data?:{isLoggedIn?:boolean};isLoggedIn?:boolean}>('/api/'+p.id+'/status').catch(()=>null);return s&&(s.data||s).isLoggedIn&&['boss','51job'].includes(p.id)?p.id:null})),
      workspaceRequest<{documents:ResumeDocument[]}>('/api/resumes'),
    ]).then(([items,flows,prefs,logged,workspace])=>{if(!active)return;setDocuments(workspace.documents);setProfiles(items.filter(p=>p.sourceCurrent));setProfileId(items.find(p=>p.sourceCurrent)?.id||'');setSelected(logged.filter(p=>p!==null));setHistory(flows);setFlow(flows.find(f=>f.stage!=='stopped')||null);if(prefs.criteria){setKeyword(prefs.criteria.keywords[0]||'');setCity(prefs.criteria.city);setMin(prefs.criteria.minMonthly?.toString()||'');setMax(prefs.criteria.maxMonthly?.toString()||'')}}).catch(e=>{if(active)setError(e.message)})
    return()=>{active=false}
  },[open])
  useEffect(()=>{
    setOffset(0);setReceipts(emptyResults);setRules({})
    if(!flow?.id)return
    let active=true
    workspaceRequest<Rules>('/api/delivery/flows/'+flow.id+'/rules',{headers}).then(r=>{if(active)setRules(r)}).catch(e=>{if(active)setError(e.message)})
    return()=>{active=false}
  },[flow?.id])
  useEffect(()=>{
    if(!open||!flow||busy)return
    const path='/api/delivery/flows/'+flow.id
    let active=true,timer:ReturnType<typeof setTimeout>
    async function load(){
      try{
        const [f,files,records]=await Promise.all([
          workspaceRequest<Flow>(path,{headers}),
          workspaceRequest<Attachment[]>(path+'/attachments',{headers}),
          workspaceRequest<Results>(path+'/receipts?offset='+offset,{headers})
        ])
        if(active){setFlow(f);setAttachments(files);setReceipts(records)}
      }catch(e){if(active)setError(e instanceof Error?e.message:'进度读取失败')}
      finally{if(active)timer=setTimeout(load,3500)}
    }
    void load()
    return()=>{active=false;clearTimeout(timer)}
  },[open,flow?.id,offset,busy,revision])
  useEffect(()=>{if(flow?.stage==='conditions')setChosen(flow.platforms.filter(p=>p.phase==='synced'&&isFlowPlatform(p.platform)).map(p=>p.platform))},[flow?.id,flow?.stage])
  async function run(action:()=>Promise<Flow|null>){setBusy(true);setError('');try{const f=await action();if(!f)return;setFlow(f);setHistory(old=>[f,...old.filter(v=>v.id!==f.id)])}catch(e){setError(e instanceof Error?e.message:'当前操作未完成')}finally{setBusy(false)}}
  async function parseDocument(document:ResumeDocument){
    const items=sourceItems(document)
    if(!items.length)throw new Error('这份简历尚未识别出独立经历，请在简历工作台核对标题与段落。')
    const profile=await workspaceRequest<Profile>('/api/resumes/profiles',{method:'POST',headers:{'Content-Type':'application/json','X-GetJobs-Online-Experience':'1'},body:JSON.stringify({documentId:document.id,sourceRevision:document.revision,items})})
    setProfiles(old=>[profile,...old.filter(p=>p.id!==profile.id)]);setProfileId(profile.id);return profile
  }
  async function prepare(){
    const profile=source
    if(profileId.startsWith('document:')){const document=documents.find(d=>d.id===profileId.slice(9));if(document){
      await parseDocument(document)
      return null
    }}
    if(!profile)throw new Error('请选择或上传简历。')
    return workspaceRequest<Flow>('/api/delivery/flows',{method:'POST',headers,body:JSON.stringify({profileId:profile.id,revision:profile.revision,platforms:selected,extended:selected.some(p=>p==='liepin'||p==='zhilian')})})
  }
  async function upload(file:File){
    setBusy(true);setError('');try{
      if(file.size>5*1024*1024)throw new Error('请选择 5 MB 以内的简历。')
      const data=new FormData();data.append('file',file,file.name.replace(/\.markdown$/i,'.md'))
      const imported=await workspaceRequest<{content:string;warnings:string[]}>('/api/resumes/import',{method:'POST',body:data})
      const document=documents.find(d=>d.content===imported.content)||await workspaceRequest<ResumeDocument>('/api/resumes/documents',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({title:file.name.replace(/\.[^.]+$/,'').slice(0,120),content:imported.content,revision:0})})
      setDocuments(old=>[document,...old.filter(v=>v.id!==document.id)]);await parseDocument(document)
      if(imported.warnings?.length)setError(imported.warnings.join('；'))
    }catch(e){setError(e instanceof Error?e.message:'简历导入未完成')}finally{setBusy(false)}
  }
  function saveConditions(flowId:string){
    const terms=keyword.split(/[、,，\n]/).map(item=>item.trim()).filter(Boolean)
    if(terms.length!==1){setError('一键投递当前只支持一个岗位关键词。');return}
    void run(async()=>{
      const path='/api/delivery/flows/'+flowId
      await workspaceRequest(path+'/rules',{method:'PUT',headers,body:JSON.stringify(rules)})
      return workspaceRequest<Flow>(path+'/conditions',{method:'PUT',headers,body:JSON.stringify({keywords:terms,city,minMonthly:min?Number(min):null,maxMonthly:max?Number(max):null,platforms:chosen})})
    })
  }
  const source=profiles.find(p=>p.id===(flow?.profileId||profileId))
  const gaps=source?.items.flatMap(({title,entry:e})=>{
    const fields=[!e.kind&&'类别',!e.name&&'名称',!e.start&&'起始时间',!e.end&&'结束时间',e.simulated&&'真实性待核对',
      e.kind==='EDUCATION'?(!e.degree||!e.major||!e.educationType)&&'学历、专业或就读形式':!e.role&&'角色']
    const missing=fields.filter(Boolean)
    return missing.length?[title+' · '+missing.join('、')]:[]
  })||[]
  const rawSource=documents.find(d=>d.id===source?.documentId&&d.revision===source.sourceRevision)
  const suspect=rawSource?.content.split(/\r?\n/).flatMap((line,i)=>{
    if(!/\d{4}[-./年]\d{1,2}月?\s*(?:至|[-–—~～])\s*(?:\d{4}|至今|present)/i.test(line))return []
    if(source?.items.some(r=>r.source&&i+1>=r.source.startLine&&i+1<=r.source.endLine))return []
    return ['第 '+(i+1)+' 行 · '+line.slice(0,96)]
  })||[]
  const ready=flow?.platforms.filter(p=>p.phase==='synced'&&isFlowPlatform(p.platform))||[]
  const delivering=flow&&['running','partial','paused','stopped'].includes(flow.stage)
  const stage=delivering?3:flow&&['conditions','ready'].includes(flow.stage)?2:1
  return <SidePanel open={open} title="一键投递" onClose={onClose}>
    <div className="web-actions" aria-label="流程步骤">{['同步简历','求职条件','投递回执'].map((s,i)=><span key={s} className="web-tag" aria-current={stage===i+1?'step':undefined}>{i+1}. {s}{stage===i+1?' · 当前':''}</span>)}</div>
    {!!history.length&&<details className="flow-config-detail"><summary>最近批次</summary>
      {history.map(f=><div key={f.id}><Button variant="ghost" disabled={busy||flow?.id===f.id} onClick={()=>{setError('');setFlow(f)}}>
        {new Date(f.createdAt).toLocaleString('zh-CN',{hour12:false})} · {f.platforms.map(p=>platforms.find(v=>v.id===p.platform)?.name).join('、')}
      </Button></div>)}
    </details>}
    {!flow?<>
      <label className="web-field">选择简历<select value={profileId} onChange={e=>setProfileId(e.target.value)}><option value="" disabled>选择已保存简历或上传文件</option>{profiles.map(p=><option key={p.id} value={p.id}>{documents.find(d=>d.id===p.documentId)?.title||'简历'} · {p.items.length} 条经历</option>)}{documents.filter(d=>!profiles.some(p=>p.documentId===d.id&&p.sourceRevision===d.revision)).map(d=><option key={d.id} value={'document:'+d.id}>{d.title} · 自动解析</option>)}</select></label>
      <label className="flow-link">上传简历<input className="sr-only" type="file" disabled={busy} accept=".pdf,.docx,.txt,.md,.markdown" onChange={e=>{const file=e.target.files?.[0];if(file)void upload(file);e.target.value=''}}/></label>
      {source&&<p className="flow-muted">{['EDUCATION','WORK','INTERNSHIP','PROJECT'].map((kind,i)=>['教育','工作','实习','项目'][i]+' '+source.items.filter(r=>r.entry.kind===kind).length).join(' · ')}</p>}
      {(!!gaps.length||!!suspect.length)&&<details open className="flow-config-detail"><summary>待核对的经历 · {gaps.length} 条，疑似漏项 · {suspect.length} 行</summary>
        {suspect.map(line=><p key={line}>{line}</p>)}
        {gaps.map((item,i)=><p key={i}>{item}</p>)}<Link href="/resume" className="flow-link">到简历工作台补充</Link>
      </details>}
      <details className="flow-config-detail"><summary>平台 · {selected.length} 个</summary>{flowPlatforms.map(p=><label key={p.id} className="flow-checkbox"><input type="checkbox" checked={selected.includes(p.id)} onChange={e=>setSelected(old=>e.target.checked?[...old,p.id]:old.filter(x=>x!==p.id))}/>{p.name}</label>)}</details>
      <p className="flow-muted">猎聘、智联为试用，需手动勾选。网站字段无法核对时会暂停该站。</p>
      <Button disabled={busy||!profileId||!selected.length} onClick={()=>void run(prepare)}>{busy?'正在准备…':profileId.startsWith('document:')?'解析并核对':'同步在线简历'}</Button>
      {!selected.length&&<Link className="flow-link" href="/connections">扫码登录招聘平台</Link>}
      {!profiles.length&&<Link className="flow-link" href="/resume">导入简历并核对四类经历</Link>}
    </>:<>
      {delivering&&<h3 role="status">{{running:'投递中',partial:'部分平台暂停',paused:'全部暂停',stopped:'已停止'}[flow.stage]}</h3>}
      <p className="flow-muted">档案修订 {flow.profileRevision}{source?.revision===flow.profileRevision?' · '+source.items.length+' 条经历':''}</p>
      {flow.platforms.map(p=><section key={p.platform} className="flow-platform-tool"><div className="web-actions"><strong>{platforms.find(x=>x.id===p.platform)?.name}</strong><span className="web-tag">{names[p.phase]||p.phase}</span></div>{p.deliveryTask&&['blocked','waiting_login','needs_review','stopped'].includes(p.phase)?<>
        <p className="flow-scope">{p.message.split('\n')[0]}</p>
        {p.phase==='waiting_login'&&<Link className="flow-link" href="/connections">恢复登录</Link>}
        {flow.stage!=='stopped'&&p.phase!=='needs_review'&&<Button disabled={busy} size="sm" variant="outline" onClick={()=>void run(()=>workspaceRequest('/api/delivery/flows/'+flow.id+'/resume/'+p.platform,{method:'POST',headers}))}>继续该站</Button>}
      </>:p.material?<p className="flow-muted">在线简历：{p.material.resumeLabel}</p>:null}<details><summary>查看进度</summary><p className="flow-scope">{p.message}</p>{attachments.filter(a=>a.platform===p.platform).map(a=><p key={a.sha256} className="flow-muted">投递附件：{a.filename} · {a.status}<br/>文件指纹：{a.sha256.slice(0,12)}</p>)}{p.syncTask&&<Button variant="ghost" size="sm" onClick={()=>void workspaceRequest('/api/resumes/online-experience/tasks/'+p.syncTask+'/show',{method:'POST',headers:{'X-GetJobs-Online-Experience':'1'}}).catch(e=>setError(e.message))}>查看填写页面</Button>}<Link className="flow-link" href={'/'+p.platform}>平台设置与记录</Link></details></section>)}
      {flow.stage==='conditions'&&ready.length>0&&<fieldset disabled={busy}>
        <label className="web-field">岗位（一个关键词）<input value={keyword} maxLength={100} placeholder="如：AI产品经理" onChange={e=>setKeyword(e.target.value)}/></label>
        <label className="web-field">城市<input value={city} placeholder="如：北京" onChange={e=>setCity(e.target.value)}/></label>
        <div className="grid grid-cols-2 gap-4"><label className="web-field">最低月薪（元）<input type="number" min="0" value={min} placeholder="不限" onChange={e=>setMin(e.target.value)}/></label><label className="web-field">最高月薪（元）<input type="number" min="0" value={max} placeholder="不限" onChange={e=>setMax(e.target.value)}/></label></div>
        <details><summary>本次投递平台 · {chosen.length} 个</summary>{ready.map(p=><label key={p.platform} className="flow-checkbox"><input type="checkbox" checked={chosen.includes(p.platform)} onChange={e=>setChosen(old=>e.target.checked?[...old,p.platform]:old.filter(x=>x!==p.platform))}/>{platforms.find(x=>x.id===p.platform)?.name}</label>)}</details>
        <Filters rules={rules} change={setRules} job51={chosen.includes('51job')}/>
        <Button disabled={busy||!chosen.length||!keyword.trim()||!city.trim()} onClick={()=>saveConditions(flow.id)}>保存求职条件</Button>
      </fieldset>}
      {flow.stage==='ready'&&<p className="flow-muted">{flow.platforms.filter(p=>p.message.startsWith('意向已核对')).map(p=>({
        boss:'BOSS 只发送文字', '51job':rules.requireAttachment?'51job 要求 PDF 审核通过且已默认选中':'51job 沿用网站当前材料设置',
        zhilian:'智联弹窗只选在线简历',liepin:'猎聘核对沟通结果'
      } as Record<string,string>)[p.platform]).join(' · ')}</p>}
      {flow.stage==='ready'&&<Button disabled={busy} onClick={()=>void run(()=>workspaceRequest('/api/delivery/flows/'+flow.id+'/start',{method:'POST',headers}))}>{busy?'正在核对材料…':'开始投递'}</Button>}
      {(delivering||flow.stage==='syncing')&&flow.stage!=='stopped'&&<Button variant="outline" disabled={busy} onClick={()=>void run(()=>workspaceRequest('/api/delivery/flows/'+flow.id+'/stop',{method:'POST',headers}))}>{flow.stage==='syncing'?'停止本批填写':'停止本批投递'}</Button>}
      {!delivering&&flow.stage!=='syncing'&&<div className="web-actions">
        <Button variant="ghost" disabled={busy} onClick={()=>void run(()=>workspaceRequest('/api/delivery/flows/'+flow.id+'/retry',{method:'POST',headers}))}>重新核对简历</Button>
        <Button variant="ghost" disabled={busy} onClick={()=>void run(()=>workspaceRequest('/api/delivery/flows/'+flow.id+'/stop',{method:'POST',headers}))}>结束本批</Button>
      </div>}
      {flow.stage==='stopped'&&<Button onClick={()=>setFlow(null)}>选择其他简历</Button>}
      <ReceiptList canRetry={['running','partial','paused'].includes(flow.stage)} data={receipts} move={setOffset} busy={busy} resolve={(platform,jobId,action)=>void run(async()=>{
        const next=await workspaceRequest<Flow>('/api/delivery/flows/'+flow.id+'/resolve',{method:'POST',headers,body:JSON.stringify({platform,jobId,action})})
        refresh(v=>v+1)
        return next
      })}/>
    </>}
    {error&&<p role="alert" className="web-notice">{error}</p>}
  </SidePanel>
}
