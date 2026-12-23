'use client'

import { useEffect, useState } from 'react'
import { useTheme } from 'next-themes'
import { Button } from '@/components/ui/button'
import { ServiceSettings, CommunicationSettings } from './ServiceSettings'
import { workspaceRequest } from '@/lib/workspace'

export default function SettingsPage(){
  const {theme,setTheme}=useTheme(),[health,setHealth]=useState(''),[busy,setBusy]=useState(false)
  useEffect(()=>{const reveal=()=>{const target=document.getElementById(window.location.hash.slice(1));if(target instanceof HTMLDetailsElement)target.open=true};reveal();window.addEventListener('hashchange',reveal);return()=>window.removeEventListener('hashchange',reveal)},[])
  async function check(){setBusy(true);try{let result:Record<string,unknown>;try{result=await workspaceRequest('/api/health')}catch{result=await workspaceRequest('/actuator/health')}setHealth('服务状态：'+String(result.status||result.state||'已响应'))}catch(error){setHealth(error instanceof Error?error.message:'检查失败，请重试。')}finally{setBusy(false)}}
  return <div className="flow-settings"><header className="web-page-heading"><h1>设置</h1></header>
    <section id="model" className="flow-settings-section"><h2>AI 服务</h2><ServiceSettings /></section>
    <details id="communication"><summary>Boss AI 沟通</summary><CommunicationSettings /></details>
    <details><summary>外观</summary><label className="web-field">显示主题<select value={theme||'light'} onChange={e=>setTheme(e.target.value)}><option value="light">浅色</option><option value="dark">深色</option></select></label></details>
    <details><summary>运行诊断</summary><div className="flow-settings-row"><span className="flow-muted">需要时检查服务连接。</span><Button variant="outline" disabled={busy} onClick={()=>void check()}>{busy?'检查中…':'检查运行状态'}</Button></div>{health&&<p className="web-notice" role="status">{health}</p>}</details>
  </div>
}
