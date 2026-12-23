'use client'

import { useCallback, useEffect, useRef, useState } from 'react'
import { API_BASE } from '@/lib/api'

export type DeliveryStatus = {
  isRunning?: boolean
  isLoggedIn?: boolean
  phase?: string
  message?: string
  confirmedThisRun?: number
  nextRunAt?: number
}

export const deliveryPhases: Record<string, string> = {
  idle: '待开始', queued: '等待执行', running: '正在投递', waiting: '等待下一轮',
  waiting_login: '等待登录后继续',
  stopping: '正在停止', stopped: '已停止', blocked: '需要核对', completed: '本轮结束',
}

export function useDeliveryStatus(platform: string) {
  const [status, setStatus] = useState<DeliveryStatus>()
  const [error, setError] = useState('')
  const mounted = useRef(false)
  const request = useRef<AbortController | null>(null)
  const refresh = useCallback(async () => {
    request.current?.abort()
    const controller = new AbortController()
    request.current = controller
    try {
      const response = await fetch(`${API_BASE}/api/${platform}/status`, { signal: controller.signal, cache: 'no-store' })
      if (!response.ok) throw new Error('任务状态暂时无法读取')
      const value = await response.json()
      if (value.success === false) throw new Error(value.message || '任务状态暂时无法读取')
      if (mounted.current && !controller.signal.aborted) { setStatus(value.data || value); setError('') }
    } catch (cause) {
      if (mounted.current && !controller.signal.aborted) setError(cause instanceof Error ? cause.message : '任务状态暂时无法读取')
    }
  }, [platform])
  useEffect(() => {
    mounted.current = true
    void refresh()
    const timer = setInterval(() => void refresh(), 3000)
    const visible = () => { if (document.visibilityState === 'visible') void refresh() }
    document.addEventListener('visibilitychange', visible)
    return () => { mounted.current = false; clearInterval(timer); request.current?.abort(); document.removeEventListener('visibilitychange', visible) }
  }, [refresh])
  return { status, error, refresh }
}

export function DeliveryStatusNotice({ status, error }: { status?: DeliveryStatus; error: string }) {
  if (error) return <p className="web-notice" role="status">状态暂未同步：{error}</p>
  if (status && !status.phase) return <p className="web-notice" role="status">后台仍在使用旧任务流程，修复版尚未加载。当前任务{status.isRunning ? '运行中' : '未运行'}。</p>
  if (!status || (!status.isRunning && (!status.phase || status.phase === 'idle'))) return null
  return <p className="flow-scope" role="status" aria-live="polite">
    <strong>{deliveryPhases[status.phase || ''] || (status.isRunning ? '任务执行中' : '已停止')}</strong>
    {status.message && ` · ${status.message}`}
    {typeof status.confirmedThisRun === 'number' && ` · 本次确认 ${status.confirmedThisRun} 条`}
    {status.nextRunAt ? ` · 下轮 ${new Date(status.nextRunAt).toLocaleTimeString('zh-CN', { hour12: false })}` : ''}
  </p>
}
