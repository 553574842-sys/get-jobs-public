'use client'

import { Button } from '@/components/ui/button'

export type Rules = {
  experienceYears?:number; degree?:string; graduationYear?:number; industry?:string
  strictPay?:boolean; similarJobs?:boolean; companyLimit?:number; ai?:boolean
  minimumScore?:number; requireAttachment?:boolean
}
type Receipt = {
  platform:string;jobId:string;title:string;company:string;url:string;phase:string;receipt:string
  updatedAt:string;outcome?:string;score?:number;reason?:string;fileStatus?:string;fileHash?:string
}
type Summary = {platform:string;confirmed:number;pending:number;replied:number;interviews:number;lastConfirmed?:string}
export type Results = {items:Receipt[];totals:Summary[];bands?:{label:string;confirmed:number;replied:number;interviews:number}[];total:number;offset:number}
export const emptyResults:Results={items:[],totals:[],total:0,offset:0}
const labels:Record<string,string>={boss:'BOSS 直聘','51job':'51job',liepin:'猎聘',zhilian:'智联招聘'}
const status:Record<string,string>={needs_review:'待核实',submitting:'等待回执',not_sent:'核实未发出',retry_allowed:'已允许重试'}
const time=(s:string)=>new Date(s).toLocaleString('zh-CN',{hour12:false})
const percent=(n:number,d:number)=>d?(100*n/d).toFixed(1)+'%':'—'

export function Filters({rules,change,job51}:{rules:Rules;change:(rules:Rules)=>void;job51:boolean}){
  function number(label:string,key:'experienceYears'|'graduationYear'|'companyLimit'|'minimumScore',min:number,max:number){
    return <label className="web-field">{label}<input type="number" min={min} max={max} placeholder="不限" value={rules[key]??''}
      onChange={e=>change({...rules,[key]:e.target.value===''?undefined:Number(e.target.value)})}/></label>
  }
  function check(label:string,key:'similarJobs'|'strictPay'|'requireAttachment'|'ai'){
    return <label className="flow-checkbox"><input type="checkbox" checked={!!rules[key]} onChange={e=>change({...rules,[key]:e.target.checked,...(key==='ai'&&!e.target.checked?{minimumScore:undefined}:{})})}/>{label}</label>
  }
  return <>
    {job51&&<div>{check('51job 要求指定 PDF 随投', 'requireAttachment')}
      <p className="flow-muted">{rules.requireAttachment?'上传并核对审核及默认选择，无法确认时暂停。':'按网站当前设置申请，不保证随投附件。'}</p></div>}
    <details className="flow-config-detail"><summary>匹配偏好与 AI</summary>
      <div className="grid grid-cols-2 gap-4">
        {number('本人工作年限','experienceYears',0,80)}
        {number('毕业年份','graduationYear',1900,2200)}
        <label className="web-field">最高学历<select value={rules.degree||''} onChange={e=>change({...rules,degree:e.target.value})}>
          <option value="">不限</option>{['高中','中专','大专','本科','硕士','博士'].map(d=><option key={d}>{d}</option>)}
        </select></label>
        <label className="web-field">行业关键词<input maxLength={60} value={rules.industry||''} onChange={e=>change({...rules,industry:e.target.value})}/></label>
        {number('每家公司本批上限','companyLimit',1,500)}
      </div>
      {check('岗位薪资下限须达到期望最低月薪','strictPay')}
      {check('跳过本批同公司近似标题','similarJobs')}
      {check('投递前用 AI 匹配 JD，并生成 BOSS 招呼语','ai')}
      {rules.ai&&<><p className="flow-muted">将本批经历摘要和职位描述发给已配置的模型。评估失败时暂停。</p>
        {number('最低匹配分（0–100）','minimumScore',0,100)}</>}
    </details>
  </>
}

export function ReceiptList({data,busy,move,resolve,canRetry}:{data:Results;busy:boolean;canRetry:boolean;move:(offset:number)=>void;resolve:(platform:string,jobId:string,action:string)=>void}){
  if(!data.total)return null
  return <section>
    {data.totals.map(s=><div key={s.platform} className="flow-platform-tool">
      <strong>{labels[s.platform]} · {['boss','liepin'].includes(s.platform)?'沟通已确认':'申请已确认'} {s.confirmed} · 待核实 {s.pending}</strong>
      {s.lastConfirmed&&<p>最近确认 {time(s.lastConfirmed)}</p>}
      <p className="flow-muted">已登记回复 {s.replied}（{percent(s.replied,s.confirmed)}） · 面试 {s.interviews}（{percent(s.interviews,s.confirmed)}）</p>
    </div>)}
    {!!data.bands?.some(b=>b.label!=='未评分')&&<details className="flow-config-detail"><summary>按匹配分查看回复和面试</summary>
      {data.bands.map(b=><p key={b.label}>{b.label} · 已确认 {b.confirmed} · 回复 {b.replied}（{percent(b.replied,b.confirmed)}） · 面试 {b.interviews}（{percent(b.interviews,b.confirmed)}）</p>)}
    </details>}
    <details className="flow-config-detail"><summary>岗位回执 · {data.total} 条</summary>
      {data.items.map(r=><div className="flow-platform-tool" key={r.platform+r.jobId}>
        <strong>{r.title}</strong>
        <p>{r.company} · {labels[r.platform]} · {r.phase==='confirmed'?(['boss','liepin'].includes(r.platform)?'已沟通':'已申请'):status[r.phase]||r.phase}</p>
        <p className="flow-muted">{time(r.updatedAt)} · {r.receipt}</p>
        {r.platform==='51job'&&<p className="flow-muted">{r.fileStatus?'操作时附件'+(r.fileHash?' '+r.fileHash:'')+' · '+r.fileStatus:'操作时未绑定指定附件'} · 未取得附件送达证明</p>}
        {r.phase==='not_sent'&&canRetry&&<Button variant="outline" size="sm" disabled={busy} onClick={()=>{
          if(window.confirm('确认原批次再次匹配「'+r.title+'」时允许重试一次？'))resolve(r.platform,r.jobId,'allow_retry')
        }}>允许原批次重试一次</Button>}
        {r.reason&&<p>{r.score!=null?r.score+' 分 · ':''}{r.reason}</p>}
        {/^https:\/\//.test(r.url)&&<a className="flow-link" href={r.url} target="_blank" rel="noreferrer">查看岗位</a>}
        {r.phase==='needs_review'&&<div className="web-actions">{[['sent','已核实发出'],['not_sent','已核实未发出']].map(([action,title])=>
          <Button key={action} size="sm" variant="outline" disabled={busy} onClick={()=>{if(window.confirm('已在网站核对「'+r.title+'」并确认'+title.slice(3)+'？'))resolve(r.platform,r.jobId,action)}}>{title}</Button>)}</div>}
        {r.phase==='confirmed'&&<label className="web-field">登记进度<select disabled={busy} value={r.outcome||'none'} onChange={e=>resolve(r.platform,r.jobId,e.target.value)}>
          <option value="none">未登记</option><option value="reply">已回复</option><option value="interview">已约面试</option>
        </select></label>}
      </div>)}
      <div className="web-actions">
        <Button variant="outline" disabled={!data.offset} onClick={()=>move(Math.max(0,data.offset-25))}>上一页</Button>
        <span>{Math.floor(data.offset/25)+1} / {Math.ceil(data.total/25)}</span>
        <Button variant="outline" disabled={data.offset+25>=data.total} onClick={()=>move(data.offset+25)}>下一页</Button>
      </div>
    </details>
  </section>
}
