'use client'

import { useEffect, useState } from 'react'
import { Button } from '@/components/ui/button'
import HelpTip from '@/components/ui/help-tip'
import { workspaceRequest } from '@/lib/workspace'

type Service = { HOOK_URL: string; BASE_URL: string; API_KEY: string; MODEL: string; BOT_IS_SEND: string }
export function ServiceSettings() {
  const [value, setValue] = useState<Service | null>(null), [error, setError] = useState(''), [notice, setNotice] = useState(''), [busy, setBusy] = useState(false), [attempt, setAttempt] = useState(0), [visible, setVisible] = useState(false)
  useEffect(() => {
    const controller = new AbortController()
    workspaceRequest<{ success: boolean; data: Record<string, string> }>('/api/config', { signal: controller.signal }).then(result => {
      if (!result.success || !result.data) throw new Error('配置读取失败')
      const data = result.data
      setValue({ HOOK_URL: data.HOOK_URL || '', BASE_URL: data.BASE_URL || '', API_KEY: data.API_KEY || '', MODEL: data.MODEL || '', BOT_IS_SEND: ['1','true'].includes(String(data.BOT_IS_SEND).toLowerCase()) ? '1' : '0' }); setError('')
    }).catch(error => { if (!controller.signal.aborted) setError(error.message) })
    return () => controller.abort()
  }, [attempt])
  async function save() {
    if (!value) return
    setBusy(true); setNotice(''); setError('')
    try { const result = await workspaceRequest<{ success: boolean; message?: string }>('/api/config', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(value) }); if (!result.success) throw new Error(result.message || '保存失败'); setNotice('服务与通知配置已保存') }
    catch (error) { setError(error instanceof Error ? error.message : '保存失败') } finally { setBusy(false) }
  }
  return <>{error && <p className="web-notice" role="alert">{error}<button className="flow-link" onClick={() => setAttempt(value => value + 1)}>重新读取</button></p>}{!value ? <p role="status">正在读取配置…</p> : <>
    <label className="web-field">模型名称<input value={value.MODEL} disabled={busy} onChange={event => setValue({ ...value, MODEL: event.target.value })} /></label>
    <label className="web-field">API 密钥<div className="flow-secret"><input autoComplete="off" type={visible ? 'text' : 'password'} value={value.API_KEY} disabled={busy} onChange={event => setValue({ ...value, API_KEY: event.target.value })} /><button onClick={() => setVisible(previous => !previous)}>{visible ? '隐藏' : '显示'}</button></div></label>
    <label className="web-field"><span className="web-heading-help">API 地址 <HelpTip label="API 地址">岗位诊断及 Boss AI 沟通使用本服务。岗位研究与经历整理沿用当前 GPT / Codex 流程。</HelpTip></span><input value={value.BASE_URL} disabled={busy} onChange={event => setValue({ ...value, BASE_URL: event.target.value })} /></label>
    <details className="flow-config-detail"><summary>企业微信通知</summary><label className="flow-checkbox"><input type="checkbox" checked={value.BOT_IS_SEND === '1'} disabled={busy} onChange={event => setValue({ ...value, BOT_IS_SEND: event.target.checked ? '1' : '0' })} />启用通知</label><label className="web-field">Webhook URL<input type="password" autoComplete="off" value={value.HOOK_URL} disabled={busy} onChange={event => setValue({ ...value, HOOK_URL: event.target.value })} /></label></details>
    <Button disabled={busy} onClick={() => void save()}>{busy ? '保存中…' : '保存服务配置'}</Button>{notice && <p className="flow-muted" role="status">{notice}</p>}
  </>}</>
}

export function CommunicationSettings() {
  const [value, setValue] = useState<{ introduce: string; prompt: string } | null>(null), [enabled, setEnabled] = useState(false), [error, setError] = useState(''), [notice, setNotice] = useState(''), [busy, setBusy] = useState(false), [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    Promise.all([workspaceRequest<{ success: boolean; data: { introduce: string; prompt: string } }>('/api/ai/config', { signal: controller.signal }), workspaceRequest<{ config: { enableAi: unknown } }>('/api/boss/config', { signal: controller.signal })]).then(([ai, boss]) => {
      if (!ai.success || !ai.data || !boss.config) throw new Error('AI 沟通配置读取失败')
      setValue({ introduce: ai.data.introduce || '', prompt: ai.data.prompt || '' }); setEnabled(['1','true','on'].includes(String(boss.config.enableAi).toLowerCase())); setError('')
    }).catch(error => { if (!controller.signal.aborted) setError(error.message) })
    return () => controller.abort()
  }, [attempt])
  async function save() {
    if (!value) return
    setBusy(true); setError(''); setNotice('')
    try {
      const result = await workspaceRequest<{ success: boolean; message?: string }>('/api/ai/config', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(value) })
      if (!result.success) throw new Error(result.message || '介绍与提示词保存失败')
      try { await workspaceRequest('/api/boss/config', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ enableAi: enabled ? 1 : 0 }) }) }
      catch { throw new Error('介绍与提示词已保存；Boss AI 开关保存失败，请重试。') }
      setNotice('AI 沟通配置已保存')
    } catch (error) { setError(error instanceof Error ? error.message : '保存失败') } finally { setBusy(false) }
  }
  return <>{error && <p className="web-notice" role="alert">{error}<button className="flow-link" onClick={() => setAttempt(value => value + 1)}>重新读取</button></p>}{!value ? <p role="status">正在读取配置…</p> : <><label className="flow-checkbox"><input type="checkbox" checked={enabled} disabled={busy} onChange={event => setEnabled(event.target.checked)} />启用 Boss AI 沟通</label><label className="web-field">个人技能与介绍<textarea rows={5} value={value.introduce} disabled={busy} onChange={event => setValue({ ...value, introduce: event.target.value })} /></label><details className="flow-config-detail"><summary>高级：沟通提示词</summary><label className="web-field">提示词<textarea rows={8} value={value.prompt} disabled={busy} onChange={event => setValue({ ...value, prompt: event.target.value })} /></label></details><Button disabled={busy} onClick={() => void save()}>{busy ? '保存中…' : '保存沟通配置'}</Button>{notice && <p className="flow-muted" role="status">{notice}</p>}</>}</>
}
