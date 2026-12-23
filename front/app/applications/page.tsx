'use client'

import { useEffect, useRef, useState } from 'react'
import Link from 'next/link'
import { Button } from '@/components/ui/button'
import SidePanel from '@/components/ui/side-panel'
import HelpTip from '@/components/ui/help-tip'
import JobSearchPreferences,{readPreferences} from './JobSearchPreferences'
import DeliveryPanel,{receiptKey,type DeliveryReceipt} from './DeliveryPanel'
import { platforms,workspaceRequest,timeLabel } from '@/lib/workspace'
import { deliveryPhases } from '@/app/components/DeliveryTaskStatus'
import OneClickFlow from './OneClickFlow'
import StandaloneReview from './StandaloneReview'

type Status = { isRunning?:boolean;running?:boolean;isLoggedIn?:boolean;message?:string;phase?:string;confirmedThisRun?:number;nextRunAt?:number;resumeAvailable?:boolean;recovered?:boolean;taskId?:string;data?:Status }
type StartResponse = { success?:boolean;status?:string;message?:string }
type QuickResult = { platform:string;message:string;started:boolean }
const phases:Record<string,string>={idle:'待开始',login:'登录中',waiting_login:'等待登录后继续',searching:'搜索岗位',applying:'填写申请',questions:'等待补充答案',unsupported:'需要检查页面',review:'等待确认提交',submitting:'等待提交结果',paused:'已暂停',stopped:'已停止',blocked:'需要处理',completed:'本轮结束',...deliveryPhases}
export default function ApplicationsPage(){
  const [flowOpen,setFlowOpen]=useState(false)
  const [values,setValues]=useState<Record<string,{state?:Status;error?:string}>>({}),[attempt,setAttempt]=useState(0),[deliveryOpen,setDeliveryOpen]=useState(false)
  const [receipts,setReceipts]=useState<DeliveryReceipt[]>([]),[selected,setSelected]=useState(''),[toolsOpen,setToolsOpen]=useState(false),[busy,setBusy]=useState(''),[error,setError]=useState('')
  const [preferencesOpen,setPreferencesOpen]=useState(false),[quickError,setQuickError]=useState('')
  const [quickResults,setQuickResults]=useState<QuickResult[]>([]),quickStarting=useRef(false)
  function loadReceipts(){try{const value=JSON.parse(localStorage.getItem(receiptKey)||'[]');if(Array.isArray(value))setReceipts(value.filter(item=>item&&typeof item.platform==='string'&&typeof item.at==='string'))}catch{/* The live task status remains authoritative. */}}
  useEffect(()=>{loadReceipts();const parameters=new URL(window.location.href).searchParams;if(parameters.get('prepare')==='1')setDeliveryOpen(true);if(parameters.get('tools')==='1')setToolsOpen(true)},[])
  useEffect(()=>{const controller=new AbortController();function refresh(){for(const platform of platforms)workspaceRequest<Status>('/api/'+platform.id+'/status',{signal:controller.signal}).then(result=>{if(!controller.signal.aborted)setValues(current=>({...current,[platform.id]:{state:result.data||result}}))}).catch(error=>{if(!controller.signal.aborted)setValues(current=>({...current,[platform.id]:{error:error.message}}))})}refresh();const timer=setInterval(refresh,10000);return()=>{controller.abort();clearInterval(timer)}},[attempt])
  const active=platforms.filter(item=>{const value=values[item.id]?.state;return value?.isRunning||value?.running||value?.resumeAvailable||['questions','unsupported','review','blocked','paused','submitting'].includes(value?.phase||'')})
  const previous=platforms.filter(item=>!active.some(current=>current.id===item.id)&&(receipts.some(receipt=>receipt.platform===item.id)||['completed','stopped'].includes(values[item.id]?.state?.phase||'')))
  const waiting=active.filter(item=>['questions','unsupported','review','blocked','waiting_login'].includes(values[item.id]?.state?.phase||''))
  const failures=platforms.filter(item=>values[item.id]?.error)
  const detail=platforms.find(item=>item.id===selected),detailState=values[selected]?.state,receipt=receipts.find(item=>item.platform===selected)
  function label(id:string){const value=values[id];return value?.error?'状态读取失败':!value?'读取中':value.state?.phase?phases[value.state.phase]||value.state.phase:value.state?.isRunning||value.state?.running?'任务运行中':'当前未运行'}
  async function command(action:string){setBusy(action);setError('');try{await workspaceRequest(action==='finish'?'/api/delivery/tasks/'+selected+'/stop':'/api/'+selected+'/'+action,{method:'POST',headers:action==='finish'?{'X-GetJobs-Delivery':'1'}:undefined});setAttempt(value=>value+1)}catch(error){setError(error instanceof Error?error.message:'操作失败，请重试。')}finally{setBusy('')}}
  async function quickStart(){ setFlowOpen(true) }
  return <>
    <header className="web-page-heading flow-heading"><h1>投递</h1><div className="web-actions"><Button variant="ghost" disabled={Boolean(busy)} onClick={()=>setPreferencesOpen(true)}>求职条件</Button><Button variant="outline" disabled={Boolean(busy)} onClick={()=>setDeliveryOpen(true)}>新建投递</Button><Button disabled={Boolean(busy)} onClick={()=>void quickStart()}>{busy==='quick-start'?'正在开投…':'一键开投'}</Button><HelpTip label="一键开投">按顺序同步在线简历、填写求职条件、核对材料并开始投递。进度保存在当前工作区，关闭面板后可继续。</HelpTip></div></header>
    {quickError&&<p role="alert" className="web-notice">{quickError}</p>}
    {quickResults.length>0&&<section className="web-notice" aria-label="一键开投结果"><strong>{busy==='quick-start'?'正在检查各平台':'已加入队列 '+quickResults.filter(item=>item.started).length+' 个平台'}</strong>{quickResults.map(result=><p key={result.platform}>{platforms.find(item=>item.id===result.platform)?.name}：{result.message}{!result.started&&<>{' '}<Link className="flow-link" href={'/'+result.platform}>查看</Link></>}</p>)}</section>}
    <StandaloneReview refresh={attempt}/>
    {waiting.length>0&&<section className="flow-todos"><h2>需要处理</h2>{waiting.map(item=><button key={item.id} className="flow-source-row" onClick={()=>setSelected(item.id)}><strong>{item.name} · {label(item.id)}</strong><span>{values[item.id]?.state?.message||'查看当前任务'}</span></button>)}</section>}
    {failures.length>0&&<details className="web-notice"><summary>{failures.length} 个平台状态暂不可读取</summary>{failures.map(item=><p key={item.id}>{item.name}：{values[item.id]?.error}</p>)}<Button size="sm" variant="ghost" onClick={()=>setAttempt(value=>value+1)}>重新读取</Button></details>}
    {!Object.keys(values).length?<div className="flow-skeleton" role="status">正在读取任务…</div>:active.length?<><div className="flow-list-head"><h2>平台任务</h2><Button variant="ghost" onClick={()=>setAttempt(value=>value+1)}>刷新</Button></div><div className="flow-task-list">{active.map(item=>{const start=receipts.find(receipt=>receipt.platform===item.id);return <button key={item.id} className="flow-task-row" onClick={()=>setSelected(item.id)}><div><h3>{item.name}</h3><p>{values[item.id]?.state?.message||'查看实际任务记录'}</p>{typeof values[item.id]?.state?.confirmedThisRun==='number'&&<p>本次确认 {values[item.id]?.state?.confirmedThisRun} 条</p>}</div><span className="web-tag">{label(item.id)}</span><div><span className="flow-muted">启动时的简历</span><p>{start?.artifactTitle||'在平台管理中核对'}</p></div>{start&&<time>{timeLabel(start.at)}</time>}</button>})}</div></>:<section className="flow-first"><h2>当前没有运行中的任务</h2><p>已有成品可以直接准备投递，无需重新生成。</p><Button variant="outline" asChild><Link href="/jobs">选择岗位方向</Link></Button></section>}
    {previous.length>0&&<details className="flow-task-history"><summary>历史任务 · {previous.length}</summary>{previous.map(item=><button key={item.id} className="flow-source-row" onClick={()=>setSelected(item.id)}><strong>{item.name}</strong><span>{label(item.id)}</span></button>)}</details>}
    <div className="web-actions flow-subheading"><button className="flow-link" onClick={()=>setToolsOpen(true)}>管理平台与查看记录</button></div>
    <SidePanel open={Boolean(selected)} title={detail?.name+' · 任务详情'} onClose={()=>setSelected('')}>
      <span className="web-tag">{label(selected)}</span><p className="flow-scope">{detailState?.message||values[selected]?.error||'请读取当前状态。'}</p>{typeof detailState?.confirmedThisRun==='number'&&<p>本次确认 {detailState.confirmedThisRun} 条{detailState.nextRunAt?' · 下轮 '+new Date(detailState.nextRunAt).toLocaleTimeString('zh-CN',{hour12:false}):''}</p>}{error&&<p role="alert" className="web-notice">{error}</p>}
      {receipt&&<details className="flow-subheading"><summary>启动时的范围与成品</summary><p className="flow-scope">{receipt.scope}</p><p>{receipt.artifactTitle}</p>{receipt.artifactId&&<Link className="flow-link" href={'/resume?artifact='+encodeURIComponent(receipt.artifactId)}>核对启动时的成品文件</Link>}<p className="flow-muted">启动记录表示平台接受了任务请求；实际沟通、提交和待核实结果请查看申请记录。</p></details>}
      <div className="web-actions">{selected==='linkedin'&&detailState?.phase==='paused'?<Button disabled={Boolean(busy)} onClick={()=>void command('resume')}>继续任务</Button>:selected==='linkedin'&&(detailState?.isRunning||detailState?.running)?<Button variant="outline" disabled={Boolean(busy)} onClick={()=>void command('pause')}>暂停</Button>:null}{(detailState?.isRunning||detailState?.running)&&<Button variant="outline" disabled={Boolean(busy)} onClick={()=>void command('stop')}>停止当前平台任务</Button>}<Button asChild><Link href={'/'+selected}>{waiting.some(item=>item.id===selected)?'处理当前申请':'打开任务与申请记录'}</Link></Button></div>
      {selected!=='linkedin'&&!detailState?.isRunning&&!detailState?.running&&detailState?.phase==='blocked'&&<div className="web-actions"><Button variant="outline" disabled={Boolean(busy)} onClick={()=>void command('finish')}>结束旧任务</Button><HelpTip label="结束旧任务">先核对网站申请记录。结束后保留本次确认数量，再次开投会建立新任务。</HelpTip></div>}
      <h3 className="flow-subheading">结果核对</h3><p className="flow-scope">已沟通、已提交、待核实及失败分别记录。结果不确定时先核对，避免重复申请。</p><Link className="flow-link" href={selected==='linkedin'?'/linkedin':'/'+selected+'/analysis'}>查看记录、统计与导出</Link>
    </SidePanel>
    <SidePanel open={toolsOpen} title="平台与记录" onClose={()=>setToolsOpen(false)}>{platforms.map(item=><div className="flow-platform-tool" key={item.id}><h3>{item.name}</h3><p className="flow-muted">{label(item.id)}</p><div className="web-actions"><Link className="flow-link" href={'/'+item.id}>登录、条件与任务</Link><Link className="flow-link" href={item.id==='linkedin'?'/linkedin':'/'+item.id+'/analysis'}>记录与统计</Link></div></div>)}</SidePanel>
    <OneClickFlow open={flowOpen} onClose={()=>{setFlowOpen(false);setAttempt(value=>value+1)}}/>
    <JobSearchPreferences open={preferencesOpen} onClose={()=>setPreferencesOpen(false)}/>
    <DeliveryPanel open={deliveryOpen} onClose={()=>setDeliveryOpen(false)} onStarted={()=>{loadReceipts();setAttempt(value=>value+1)}}/>
  </>
}
