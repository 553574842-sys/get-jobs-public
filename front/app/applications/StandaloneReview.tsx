'use client'
import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import { platforms, workspaceRequest } from "@/lib/workspace"
type Receipt={platform:string;jobId:string;title:string;company:string;phase:string;receipt:string;updatedAt:string}
const api="/api/delivery/tasks/standalone/"
const headers={"X-GetJobs-Delivery":"1","Content-Type":"application/json"}
export default function StandaloneReview({refresh}:{refresh:number}){
  const [rows,setRows]=useState<Receipt[]>([]),[error,setError]=useState(""),[busy,setBusy]=useState(false)
  async function load(){try{setRows(await workspaceRequest<Receipt[]>(api+"pending",{headers}));setError("")}catch(e){setError(e instanceof Error?e.message:"读取待核实失败")}}
  useEffect(()=>{void load()},[refresh])
  async function resolve(r:Receipt,action:"sent"|"not_sent"){
    if(!window.confirm("请先在招聘网站的申请或聊天记录中核对「"+r.title+"」，并确认"+(action==="sent"?"已发出":"确实未发出")+"。本操作不会重发。"))return
    setBusy(true);try{setRows(await workspaceRequest<Receipt[]>(api+"resolve",{method:"POST",headers,body:JSON.stringify({platform:r.platform,jobId:r.jobId,action})}));setError("")}catch(e){setError(e instanceof Error?e.message:"核对保存失败")}finally{setBusy(false)}
  }
  if(!rows.length&&!error)return null
  return <details className="flow-config-detail"><summary>独立投递待核实 · {rows.length} 条</summary>
    <p className="flow-muted">请在相应招聘网站核对真实发送记录。待核实不等于失败；处理记录不会自动重复投递。</p>
    {error&&<p role="alert">{error}</p>}<Button variant="ghost" size="sm" disabled={busy} onClick={()=>void load()}>刷新</Button>
    {rows.map(r=><div className="flow-platform-tool" key={r.platform+":"+r.jobId}><strong>{r.title}</strong><p>{r.company} · {platforms.find(p=>p.id===r.platform)?.name||r.platform}</p><p className="flow-muted">{r.receipt} · {new Date(r.updatedAt).toLocaleString("zh-CN")}</p>
    <div className="web-actions"><Button size="sm" variant="outline" disabled={busy} onClick={()=>void resolve(r,"sent")}>已核实发出</Button><Button size="sm" variant="outline" disabled={busy} onClick={()=>void resolve(r,"not_sent")}>已核实未发出</Button></div></div>)}
  </details>
}
