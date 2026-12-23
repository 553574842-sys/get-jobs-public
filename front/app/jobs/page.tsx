'use client'

import { useEffect, useState } from 'react'
import { useRouter } from 'next/navigation'
import Link from 'next/link'
import { ArrowLeft, Search, ArrowRight } from 'lucide-react'
import { Button } from '@/components/ui/button'
import HelpTip from '@/components/ui/help-tip'
import DeliveryPanel from '@/app/applications/DeliveryPanel'
import { platforms, workspaceRequest } from '@/lib/workspace'

type Job = { id: string|number; companyName?: string; jobName?: string; jobTitle?: string; jobDescription?: string; location?: string; salary?: string }
type Page = { records?: Job[]; items?: Job[]; list?: Job[]; total?: number }
export default function JobsPage() {
  const router=useRouter()
  const [platform,setPlatform]=useState('boss'),[keyword,setKeyword]=useState(''),[query,setQuery]=useState(''),[page,setPage]=useState(1)
  const [result,setResult]=useState<{jobs:Job[];total:number;key:string}|null>(null),[failure,setFailure]=useState<{key:string;message:string}|null>(null)
  const [selected,setSelected]=useState<Job|null>(null),[attempt,setAttempt]=useState(0),[deliveryOpen,setDeliveryOpen]=useState(false),[mobileDetail,setMobileDetail]=useState(false)
  const requestKey=JSON.stringify([platform,page,query,attempt]),error=failure?.key===requestKey?failure.message:''
  const loading=platform!=='linkedin'&&result?.key!==requestKey&&failure?.key!==requestKey
  useEffect(()=>{const requested=new URL(window.location.href).searchParams.get('prepare')==='1';const timer=setTimeout(()=>setDeliveryOpen(requested),0);return()=>clearTimeout(timer)},[])
  useEffect(()=>{
    if(platform==='linkedin')return
    const controller=new AbortController()
    workspaceRequest<Page>('/api/'+platform+'/list?'+new URLSearchParams({size:'20',page:String(page),keyword:query}),{signal:controller.signal})
      .then(value=>{if(!controller.signal.aborted){const jobs=value.records||value.items||value.list||[];setResult({jobs,total:value.total??jobs.length,key:requestKey});setSelected(current=>jobs.find(job=>String(job.id)===String(current?.id))||jobs[0]||null)}})
      .catch(error=>{if(!controller.signal.aborted)setFailure({key:requestKey,message:error.message})})
    return()=>controller.abort()
  },[platform,page,query,attempt,requestKey])
  function adaptJob(job:Job){
    try{sessionStorage.setItem('getjobs.selected-job.v1',JSON.stringify({title:job.jobName||job.jobTitle||'目标岗位',description:job.jobDescription||''}));router.push('/resume?job=selected')}
    catch{setFailure({key:requestKey,message:'无法带入岗位，请重试或粘贴 JD。'})}
  }
  return <>
    <header className="web-page-heading flow-heading"><div className="web-heading-help"><h1>岗位</h1><HelpTip label="岗位">搜索平台已保存的岗位记录；完整 JD 可直接带入简历。新岗位发现沿用平台的搜索任务。</HelpTip></div><Button variant="outline" onClick={()=>setDeliveryOpen(true)}>准备投递</Button></header>
    <form className="flow-job-search" onSubmit={e=>{e.preventDefault();setQuery(keyword);setPage(1);setAttempt(value=>value+1);setMobileDetail(false)}}><label className="web-field">搜索岗位或公司<input value={keyword} maxLength={100} onChange={e=>setKeyword(e.target.value)} placeholder="输入关键词"/></label><label className="web-field">平台<select value={platform} onChange={e=>{setPlatform(e.target.value);setPage(1);setResult(null);setSelected(null);setMobileDetail(false)}}>{platforms.map(item=><option key={item.id} value={item.id}>{item.name}</option>)}</select></label><Button disabled={loading} type="submit"><Search size={14}/>搜索</Button><Link className="flow-link" href={'/'+platform}>更多筛选</Link></form>
    {error&&<p className="web-notice" role="alert">{error}<Button variant="ghost" size="sm" onClick={()=>setAttempt(value=>value+1)}>重试</Button></p>}
    {platform==='linkedin'?<div className="flow-first"><h2>领英申请记录</h2><p>领英岗位随 Easy Apply 任务记录，保留独立问答与提交确认。</p><Button onClick={()=>setDeliveryOpen(true)}>准备领英投递</Button><Link className="flow-link" href="/linkedin">查看申请记录与条件</Link></div>:loading?<div className="flow-skeleton" role="status">正在读取岗位…</div>:result&&!result.jobs.length?<div className="flow-first"><h2>没有匹配的已保存岗位</h2><p>调整关键词，或在平台中设置岗位搜索条件。</p><Button variant="outline" onClick={()=>{setKeyword('');setQuery('');setPage(1);setAttempt(value=>value+1)}}>清空查询并刷新</Button></div>:result&&<>
      <div className={`flow-jobs ${mobileDetail?'flow-mobile-detail':''}`}><section className="flow-job-list" aria-label="岗位列表">{result.jobs.map(job=><button key={String(job.id)} className={`flow-job-item ${String(selected?.id)===String(job.id)?'is-selected':''}`} aria-pressed={String(selected?.id)===String(job.id)} onClick={()=>{setSelected(job);setMobileDetail(true)}}><h2>{job.jobName||job.jobTitle||'未提供岗位名'}</h2><p>{job.companyName||'未提供公司'}</p><span>{job.salary||'薪资未提供'} · {job.location||'地点未提供'}</span><small>{platforms.find(item=>item.id===platform)?.name}</small></button>)}</section><section className="flow-job-detail" aria-label="岗位详情">{selected&&<><button className="flow-link flow-mobile-back" onClick={()=>setMobileDetail(false)}><ArrowLeft size={14}/>返回岗位列表</button><h2>{selected.jobName||selected.jobTitle||'未提供岗位名'}</h2><p className="flow-muted">{selected.companyName||'未提供公司'} · {selected.location||'地点未提供'} · {selected.salary||'薪资未提供'}</p><div className="flow-job-detail-actions"><Button onClick={()=>adaptJob(selected)}>{selected.jobDescription?.trim()?'为此岗位改简历':'按此岗位方向准备'}<ArrowRight size={14}/></Button></div><h3>岗位职责与要求</h3><pre className="web-markdown">{selected.jobDescription||'这条记录没有完整 JD。可补充 JD，或按通用岗位方向准备。'}</pre></>}</section></div><div className="flow-pagination"><span className="flow-muted">共 {result.total} 条已保存岗位 · 第 {page} 页</span><Button variant="ghost" disabled={page===1} onClick={()=>{setPage(value=>value-1);setMobileDetail(false)}}>上一页</Button><Button variant="ghost" disabled={page*20>=result.total} onClick={()=>{setPage(value=>value+1);setMobileDetail(false)}}>下一页</Button></div>
    </>}
    <DeliveryPanel open={deliveryOpen} onClose={()=>setDeliveryOpen(false)} preferredPlatform={platform}/>
  </>
}
