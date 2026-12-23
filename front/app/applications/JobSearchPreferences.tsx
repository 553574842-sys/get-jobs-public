'use client'

import { useEffect, useState } from 'react'
import { Button } from '@/components/ui/button'
import SidePanel from '@/components/ui/side-panel'
import HelpTip from '@/components/ui/help-tip'
import { platforms, workspaceRequest } from '@/lib/workspace'

type Criteria = { keywords: string[]; city: string; minMonthly: number|null; maxMonthly: number|null; platforms: string[] }
export type SavedPreferences = { revision: number; criteria: Criteria|null; appliedPlatforms: string[]; cities: string[]; mappings: {platform:string;ready:boolean;notes:string[]}[] }
const path='/api/job-search/preferences', headers={'X-GetJobs-Preferences':'1','Content-Type':'application/json'}
export function readPreferences(){return workspaceRequest<SavedPreferences>(path,{headers})}

export default function JobSearchPreferences({open,onClose}:{open:boolean;onClose:()=>void}){
  const [saved,setSaved]=useState<SavedPreferences|null>(null),[keywords,setKeywords]=useState(''),[city,setCity]=useState(''),[min,setMin]=useState(''),[max,setMax]=useState('')
  const [selected,setSelected]=useState<string[]>(['boss','liepin','51job','zhilian']),[busy,setBusy]=useState(false),[error,setError]=useState(''),[done,setDone]=useState(false)
  useEffect(()=>{if(!open)return;let current=true;setSaved(null);setError('');setDone(false)
    readPreferences().then(value=>{if(!current)return;setSaved(value);const c=value.criteria;setKeywords(c?.keywords.join('、')||'');setCity(c?.city||'');setMin(c?.minMonthly?.toString()||'');setMax(c?.maxMonthly?.toString()||'');setSelected(c?.platforms||['boss','liepin','51job','zhilian'])}).catch(e=>{if(current)setError(e.message)})
    return()=>{current=false}
  },[open])
  async function save(){
    if(!saved)return;setBusy(true);setError('');setDone(false)
    try{
      const amount=(value:string)=>{if(!value.trim())return null;if(!/^\d+$/.test(value))throw new Error('月薪请填写非负整数，留空表示不限。');return Number(value)}
      const criteria:Criteria={keywords:keywords.split(/[、,，\n]/).map(s=>s.trim()).filter(Boolean),city:city.trim(),minMonthly:amount(min),maxMonthly:amount(max),platforms:selected}
      const draft=await workspaceRequest<SavedPreferences>(path,{method:'PUT',headers,body:JSON.stringify({revision:saved.revision,criteria})});setSaved(draft)
      if(draft.mappings.some(m=>!m.ready))throw new Error('条件已保存，部分平台无法匹配城市，请修改城市或调整平台后重新应用。')
      const applied=await workspaceRequest<SavedPreferences>(path+'/apply',{method:'POST',headers,body:JSON.stringify({revision:draft.revision,platforms:selected})});setSaved(applied);setDone(true)
    }catch(e){setError(e instanceof Error?e.message:'条件保存失败。')}finally{setBusy(false)}
  }
  return <SidePanel open={open} title="求职条件" onClose={()=>{if(!busy)onClose()}} footer={<Button disabled={busy||!saved} onClick={()=>void save()}>{busy?'正在应用…':'保存并应用'}</Button>}>
    {!saved&&!error?<p role="status" className="flow-muted">正在读取条件…</p>:saved&&<fieldset disabled={busy}>
      <label className="web-field">岗位关键词<input value={keywords} onChange={e=>{setKeywords(e.target.value);setDone(false)}} placeholder="如：AI产品经理、Agent产品经理" maxLength={1000}/></label>
      <label className="web-field">城市<input list="search-cities" value={city} onChange={e=>{setCity(e.target.value);setDone(false)}} placeholder="选择城市或全国"/><datalist id="search-cities">{saved.cities.map(name=><option key={name} value={name}/>)}</datalist></label>
      <div className="web-actions"><strong>月薪（元）</strong><HelpTip label="岗位与薪资范围">岗位标题需包含所填关键词，多个关键词用顿号分开。薪资留空表示不限；填写后匹配与区间有交集的岗位，未披露薪资或计薪单位不明确的岗位会跳过。年薪按 12 个月折算，额外薪数不计入基本月薪。</HelpTip></div>
      <div className="grid grid-cols-2 gap-4"><label className="web-field">最低<input type="number" min="0" step="1" value={min} onChange={e=>{setMin(e.target.value);setDone(false)}} placeholder="不限"/></label><label className="web-field">最高<input type="number" min="0" step="1" value={max} onChange={e=>{setMax(e.target.value);setDone(false)}} placeholder="不限"/></label></div>
      <details className="flow-config-detail"><summary>投递平台 · {selected.length} 个</summary>{platforms.filter(p=>p.id!=='linkedin').map(p=><label key={p.id} className="flow-checkbox"><input type="checkbox" checked={selected.includes(p.id)} onChange={e=>{setSelected(value=>e.target.checked?[...value,p.id]:value.filter(id=>id!==p.id));setDone(false)}}/>{p.name}</label>)}</details>
    </fieldset>}
    {done&&<p role="status" className="web-notice">已应用到 {saved?.appliedPlatforms.length} 个平台，可返回投递页开投。</p>}
    {error&&<p role="alert" className="web-notice">{error}</p>}
  </SidePanel>
}
