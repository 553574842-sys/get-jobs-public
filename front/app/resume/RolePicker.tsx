'use client'

import { useEffect, useId, useState } from 'react'
import HelpTip from '@/components/ui/help-tip'
import { publicPath } from '@/lib/api'

type Catalog = { name: string; groups: { name: string; roles: string[] }[] }
export default function RolePicker({ value, onChange, disabled, label = '目标岗位', showHelp = true, defaultExpanded = false }: {
  value: string; onChange: (value: string) => void; disabled?: boolean; label?: string; showHelp?: boolean; defaultExpanded?: boolean
}) {
  const id = useId(), [catalogs, setCatalogs] = useState<Catalog[]>([])
  const [catalog, setCatalog] = useState(0), [group, setGroup] = useState(''), [query, setQuery] = useState('')
  const [error, setError] = useState(''), [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    fetch(publicPath('/experience-roles.json'), { signal: controller.signal }).then(async response => {
      if (!response.ok) throw new Error()
      const data = await response.json()
      if (!Array.isArray(data.catalogs)) throw new Error()
      setCatalogs(data.catalogs); setError('')
    }).catch(() => { if (!controller.signal.aborted) setError('岗位目录暂不可用，仍可直接填写岗位。') })
    return () => controller.abort()
  }, [attempt])
  const normalized = query.trim().toLocaleLowerCase()
  const groups = (catalogs[catalog]?.groups || []).filter(item => !group || item.name === group)
    .map(item => ({ ...item, roles: item.roles.filter(role => !normalized || `${role} ${item.name}`.toLocaleLowerCase().includes(normalized)) }))
    .filter(item => item.roles.length)
  const options = [...new Set(catalogs.flatMap(item => item.groups.flatMap(group => group.roles)))].filter(role => !value || role.includes(value)).slice(0,50)
  return <div className="web-role-picker">
    <div className="web-field-title"><label htmlFor={id}>{label}</label>{showHelp && <HelpTip label={label}>直接填写或搜索岗位；需要浏览时再展开原招聘平台目录。</HelpTip>}</div>
    <input id={id} list={id + '-roles'} maxLength={120} disabled={disabled} value={value} onChange={e => onChange(e.target.value)} placeholder="输入岗位名称" autoComplete="off" />
    <datalist id={id + '-roles'}>{options.map(role => <option key={role} value={role} />)}</datalist>
    <details className="flow-role-directory" open={defaultExpanded || undefined}><summary>按分类浏览</summary>
      <div className="web-role-filters"><select aria-label="岗位来源" value={catalog} disabled={disabled || !catalogs.length} onChange={e => { setCatalog(Number(e.target.value)); setGroup('') }}>{!catalogs.length && <option>读取目录…</option>}{catalogs.map((item,index) => <option key={item.name} value={index}>{item.name}</option>)}</select>
        <select aria-label="岗位分类" value={group} disabled={disabled || !catalogs.length} onChange={e => setGroup(e.target.value)}><option value="">全部分类</option>{catalogs[catalog]?.groups.map(item => <option key={item.name}>{item.name}</option>)}</select>
        <input aria-label="搜索岗位" value={query} maxLength={80} disabled={disabled} onChange={e => setQuery(e.target.value)} placeholder="筛选目录" /></div>
      <select aria-label="目录中的岗位" value={value} disabled={disabled} onChange={e => { if (e.target.value) onChange(e.target.value) }}><option value="">选择岗位</option>{value && !groups.some(item => item.roles.includes(value)) && <option value={value}>{value}（当前选择）</option>}{groups.map(item => <optgroup key={item.name} label={item.name}>{item.roles.map(role => <option key={role}>{role}</option>)}</optgroup>)}</select>
      {!groups.length && catalogs.length > 0 && <p className="flow-muted">无匹配岗位，可直接在上方填写。</p>}
    </details>
    {error && <p className="web-role-error" role="alert">{error}<button onClick={() => setAttempt(value => value + 1)}>重试目录</button></p>}
  </div>
}
