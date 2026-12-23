'use client'

import { useEffect, useState, type ReactNode } from 'react'
import { Button } from '@/components/ui/button'
import HelpTip from '@/components/ui/help-tip'
import SidePanel from '@/components/ui/side-panel'
import { API_BASE } from '@/lib/api'
import { workspaceRequest } from '@/lib/workspace'
import { emptyEntry, kindLabels, sourceItems, type ExperienceEntry, type ExperienceSource, type SourceItem } from './online-experience-source'

type Platform = { id: string; name: string; status: string; message: string; url: string }
type SiteEntry = { id: string; entry: ExperienceEntry }
type Change = {
  index: number
  action: 'ADD' | 'UPDATE' | 'UNCHANGED' | 'BLOCKED'
  before: SiteEntry | null
  after: ExperienceEntry | null
  message: string | null
}
type Preview = { status: string; message: string | null; token: string | null; changes: Change[]; existing: SiteEntry[]; resumeLabel?: string | null }
type Step = { status: string; message: string; fields: string[]; priorIndustry?: string | null }
type Connection = { status: string; message: string }
type FieldGap = { index: number; field: keyof ExperienceEntry; label: string; platforms: string[]; message: string }
type Preflight = { platforms: { platform: string; preview: Preview }[]; gaps: FieldGap[] }
type FillTask = { id: string; platform: string; status: string; message: string; total: number; verified: number; unchanged: number; blocked: number;
  items: { id: string; index: number; name: string; status: string; message: string; fields: string[] }[] }
const taskFinished = new Set(['completed', 'completed_with_issues', 'cancelled'])
const taskLabels: Record<string,string> = { queued:'等待执行', running:'正在填写', checking_result:'核对保存结果',
  needs_input:'需要补充', needs_review:'需要核对', waiting_verification:'等待网站处理', pausing:'正在暂停', paused:'已暂停',
  stopping:'正在停止', completed:'整批已完成', completed_with_issues:'已完成可执行项', cancelled:'已停止' }
type Item = SourceItem & { id: number; selected: boolean; targetId: string; expanded?: boolean }
type Profile = { id: string; revision: number; sourceCurrent: boolean; items: SourceItem[] }
const profileHeaders = { 'Content-Type': 'application/json', 'X-GetJobs-Online-Experience': '1' }

const actionLabel = { ADD: '新增', UPDATE: '更新', UNCHANGED: '已有相同条目', BLOCKED: '待处理' }
const api = API_BASE + '/api/resumes/online-experience'
const statusHeading: Record<string, string> = {
  login_required: '等待登录', verification_required: '等待网站验证',
  unsupported_page: '暂无法读取', unverified: '待验证', browser_closed: '浏览器已关闭',
  draft_open: '等待关闭网站表单', website_app_required: '需要在网站或 App 接管',
  choose_resume: '等待选择简历', needs_navigation: '等待打开个人简历',
  needs_input: '需要你接管', ready_to_save: '待保存', stale_form: '需要重新核对',
  save_failed: '保存失败', save_uncertain: '保存结果待确认', readback_mismatch: '回读不一致',
  source_changed: '资料版本已更新',
  verified: '已保存并核对',
}

async function request<T>(path: string, body?: object): Promise<T> {
  const response = await fetch(api + path, body ? {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-GetJobs-Online-Experience': '1' },
    body: JSON.stringify(body),
  } : { cache: 'no-store', headers: { 'X-GetJobs-Online-Experience': '1' } })
  if (!response.ok) {
    const error = await response.json().catch(() => null)
    throw new Error(error?.message || '在线经历服务暂不可用。')
  }
  return response.json()
}

export default function OnlineExperience({ sources, onClose }: { sources: ExperienceSource[]; onClose: () => void }) {
  const [platforms, setPlatforms] = useState<Platform[]>([])
  const [platform, setPlatform] = useState('boss')
  const [sourceId, setSourceId] = useState('')
  const [items, setItems] = useState<Item[]>([])
  const [busy, setBusy] = useState('')
  const [error, setError] = useState('')
  const [preview, setPreview] = useState<Preview | null>(null)
  const [siteEntries, setSiteEntries] = useState<SiteEntry[]>([])
  const [active, setActive] = useState<number | null>(null)
  const [step, setStep] = useState<Step | null>(null)
  const [connection, setConnection] = useState<Connection | null>(null)
  const [authorized, setAuthorized] = useState(false)
  const [loaded, setLoaded] = useState(0)
  const [task, setTask] = useState<FillTask | null>(null)
  const [taskId, setTaskId] = useState('')
  const [gaps, setGaps] = useState<FieldGap[]>([])
  const [profile,setProfile]=useState<Profile|null>(null),[profileDirty,setProfileDirty]=useState(false)
  const selected = items.filter(item => item.selected)
  const site = platforms.find(entry => entry.id === platform)
  const previews = site?.status === 'read_trial' || site?.status === 'edit_trial'
  const current = preview?.changes.find(change => change.index === active)
  const ready = step?.status === 'ready_to_save'

  function attachTask(value: FillTask) {
    setTask(value); setTaskId(value.id)
    try { localStorage.setItem('getjobs.online-experience.task', value.id) } catch { /* Server progress remains durable. */ }
  }
  useEffect(() => {
    let current = true
    request<FillTask[]>('/tasks').then(tasks => {
      let saved = ''; try { saved = localStorage.getItem('getjobs.online-experience.task') || '' } catch { /* Use server task. */ }
      const remembered = tasks.find(item => item.id === saved)
      const pending = remembered && !taskFinished.has(remembered.status) ? remembered
        : tasks.find(item => !taskFinished.has(item.status)) || remembered || tasks[0]
      if (current && pending) attachTask(pending)
    }).catch(() => { /* Platform list still provides legacy single-entry access. */ })
    return () => { current = false }
  }, [])
  useEffect(() => {
    if (!taskId) return
    let current = true
    const refresh = () => request<FillTask>('/tasks/' + taskId).then(value => { if (current) setTask(value) })
      .catch(() => { if (current) setError('任务状态暂未同步，已保存的进度会保留。') })
    refresh(); const timer = setInterval(refresh, 1500)
    return () => { current = false; clearInterval(timer) }
  }, [taskId])
  async function startBatch() {
    if (!preview?.token) return
    await run('正在启动连续填写…', async () => {
      attachTask(await request<FillTask>('/tasks', { token: preview.token }))
      setPreview(null); setActive(null); setStep(null)
    })
  }
  async function taskCommand(action: string) {
    if (!taskId) return
    await run('正在更新填写任务…', async () => setTask(await request<FillTask>('/tasks/' + taskId + '/' + action, {})))
  }
  function newBatch() {
    setTask(null); setTaskId(''); resetPreview()
    try { localStorage.removeItem('getjobs.online-experience.task') } catch { /* Task history remains on the server. */ }
  }

  useEffect(() => {
    let subscribed = true
    request<Platform[]>('/platforms').then(value => { if (subscribed) setPlatforms(value) })
      .catch(() => { if (subscribed) setError('暂时无法读取在线经历平台。') })
    return () => { subscribed = false }
  }, [loaded])

  async function run(label: string, operation: () => Promise<void>) {
    setBusy(label)
    setError('')
    try { await operation() }
    catch (cause) {
      if (label === '正在保存并回读…') {
        setStep({ status: 'save_uncertain', message: '保存请求未返回结果。请先核对网站上的实际条目。', fields: [] })
      } else setError(cause instanceof Error ? cause.message : '在线经历操作失败。')
    } finally { setBusy('') }
  }

  function resetPreview() {
    setGaps([])
    setPreview(null)
    setActive(null)
    setStep(null)
    setAuthorized(false)
  }

  function chooseSource(id: string) {
    void run('正在载入经历档案…',async()=>{
      await saveProfile()
      const source=sources.find(source=>source.id===id)
      if(!source){setSourceId('');setItems([]);setProfile(null);setProfileDirty(false);setGaps([]);return}
      const parsed=sourceItems(source)
      if(!parsed.length){setSourceId(id);setItems([]);setProfile(null);setProfileDirty(false);setGaps([]);return}
      const value=await workspaceRequest<Profile>('/api/resumes/profiles',{method:'POST',headers:profileHeaders,body:JSON.stringify({documentId:id,sourceRevision:source.revision,items:parsed})})
      if(!value.sourceCurrent)throw new Error('源简历已更新，请重新载入。')
      setSourceId(id);setProfile(value);setProfileDirty(false);setGaps([])
      setItems(value.items.map((item,index)=>({...item,entry:{...item.entry,kind:item.entry.kind||''},id:index+1,selected:false,targetId:''})))
    })
  }

  async function saveProfile():Promise<Item[]>{
    if(!profile||!profileDirty)return items
    const entries=items.filter(item=>item.source?.profileId===profile.id).map(item=>({entryId:item.source!.entryId,entry:{...item.entry,kind:item.entry.kind||null}}))
    if(!entries.length)return items
    const value=await workspaceRequest<Profile>('/api/resumes/profiles/'+profile.id,{method:'PUT',headers:profileHeaders,body:JSON.stringify({revision:profile.revision,entries})})
    const latest=new Map(value.items.map(item=>[item.source?.entryId,item]))
    const rows:Item[]=items.map(item=>{const saved=item.source?.profileId===profile.id?latest.get(item.source.entryId):undefined;return saved?{...item,entry:{...saved.entry,kind:(saved.entry.kind||'') as ExperienceEntry['kind']},source:saved.source}:item})
    setProfile(value);setProfileDirty(false);setItems(rows);return rows
  }

  function updateItem(id: number, patch: Partial<Item>) {
    if (patch.selected !== undefined) setGaps([])
    if(patch.entry&&items.find(item=>item.id===id)?.source?.profileId===profile?.id&&profile)setProfileDirty(true)
    setItems(previous => previous.map(item => item.id === id ? { ...item, ...patch } : item))
  }
  function exportFields(){
    const text=items.map(item=>[item.entry.name,item.entry.kind?kindLabels[item.entry.kind]:'待分类',item.entry.role,[item.entry.start,item.entry.end].filter(Boolean).join(' — '),[item.entry.degree,item.entry.major,item.entry.educationType].filter(Boolean).join(' · '),item.entry.description,item.entry.achievement].filter(Boolean).join('\n')).join('\n\n')
    const url=URL.createObjectURL(new Blob(['\uFEFF'+text],{type:'text/plain;charset=utf-8'})),link=document.createElement('a');link.href=url;link.download='经历补充信息.txt';link.click();setTimeout(()=>URL.revokeObjectURL(url),1000)
  }

  async function read() {
    resetPreview()
    await run('正在读取网站简历…', async () => {
      const currentItems=await saveProfile()
      const report = await request<Preflight>('/preflight', { selections: [{ platform, entries: currentItems.filter(item=>item.selected).map(item => ({
        entry: { ...item.entry, kind: item.entry.kind || null },
        targetId: item.targetId === '__distinct' ? '' : item.targetId,
        distinctEntry: item.targetId === '__distinct',
        source: item.source,
      })) }] })
      const result = report.platforms[0].preview
      setGaps(report.gaps)
      setPreview(report.gaps.length ? null : result)
      if (result.status === 'ready') setSiteEntries(result.existing)
      else if (report.gaps.length) setConnection({ status: result.status, message: result.message || '请处理平台状态后重新检查。' })
    })
  }

  async function connect() {
    await run('正在检查网站连接…', async () => {
      setConnection(await request<Connection>('/connect', { platform }))
    })
  }

  async function goBack() {
    if (preview?.token) {
      await run('正在关闭当前预览…', async () => {
        await request<Step>('/cancel', { token: preview.token })
        resetPreview()
      })
    } else resetPreview()
  }

  async function close() {
    if (busy) return
    if(profileDirty){await run('正在保存补充资料…',async()=>{await saveProfile();onClose()});return}
    if (taskId) { onClose(); return }
    if (preview?.token) {
      await run('正在退出填写…', async () => {
        await request<Step>('/cancel', { token: preview.token })
        onClose()
      })
    } else onClose()
  }

  async function execute(action: 'stage' | 'recheck' | 'save', index: number) {
    if (!preview?.token) return
    const token = preview.token
    setActive(index)
    setAuthorized(false)
    await run(action === 'stage' ? '正在填写网站表单…' : action === 'recheck' ? '正在核对表单…' : '正在保存并回读…', async () => {
      const result = await request<Step>('/' + action, { token, index })
      setStep(result)
      if (action === 'save') {
        if (result.status === 'stale_form') return
        setPreview(null)
        setActive(null)
        if (result.status === 'verified') {
          const saved = selected[index]
          if (saved) updateItem(saved.id, { selected: false, targetId: '' })
        }
      } else if (!['needs_input', 'ready_to_save', 'stale_form'].includes(result.status)) {
        setPreview(null)
        setActive(null)
      }
    })
  }

  return <SidePanel open title="招聘网站在线经历" onClose={() => void close()}>
    {error && <><p className="web-notice" role="alert">{error}</p>{profile&&profileDirty&&<div className="web-actions"><span className="flow-muted">补充信息尚未保存，可先导出再重新载入。</span><Button size="sm" variant="outline" onClick={exportFields}>导出当前输入</Button><Button size="sm" variant="ghost" onClick={()=>window.location.reload()}>重新载入资料</Button></div>}</>}
    {(step?.status==='source_changed'||preview?.status==='source_changed')&&<Button variant="outline" onClick={()=>window.location.reload()}>重新载入资料</Button>}
    {busy && <p className="web-progress" role="status">{busy}</p>}
    {task && <section aria-label="连续填写进度">
      <div className="web-heading-help"><h3>{platforms.find(item => item.id === task.platform)?.name || task.platform} · {taskLabels[task.status] || task.status}</h3><HelpTip label="连续填写">本批在后台逐条保存并回读核对。关闭面板、刷新页面或填写其他平台时，本批进度会保留；需要登录、网站选项或结果核对时，处理后点继续。已确认完成的条目会跳过。</HelpTip></div>
      <p className="flow-scope" role="status">已完成 {task.verified + task.unchanged}/{task.total} · 保存确认 {task.verified} 条{task.unchanged ? ` · 相同跳过 ${task.unchanged} 条` : ''}{task.blocked ? ` · 待处理 ${task.blocked} 条` : ''}</p>
      <p className="flow-scope">{task.message}</p>
      <div className="web-actions">
        {['queued','running','checking_result'].includes(task.status) && <Button variant="outline" disabled={Boolean(busy)} onClick={() => void taskCommand('pause')}>暂停</Button>}
        {['paused','needs_input','needs_review','waiting_verification'].includes(task.status) && <Button disabled={Boolean(busy)} onClick={() => void taskCommand('resume')}>继续填写</Button>}
        {!taskFinished.has(task.status) && <><Button variant="outline" disabled={Boolean(busy)} onClick={() => void taskCommand('show')}>打开当前网站</Button><Button variant="ghost" disabled={Boolean(busy)} onClick={() => void taskCommand('stop')}>停止本批</Button></>}
        {taskFinished.has(task.status) && <Button disabled={Boolean(busy)} onClick={newBatch}>新建填写</Button>}
      </div>
      {!taskFinished.has(task.status) && <button className="flow-link flow-subheading" type="button" disabled={Boolean(busy)} onClick={newBatch}>填写其他平台</button>}
      <details className="flow-subheading"><summary>条目进度 · {task.total}</summary>{task.items.map(item => <div key={item.id} className="border-b border-border py-3"><strong>{item.index + 1}. {item.name}</strong><p className="flow-muted">{item.status === 'verified' ? '已保存并核对' : item.status === 'unchanged' ? '已有相同内容' : item.message || '等待执行'}</p>{item.fields.length > 0 && <p>{item.fields.join('、')}</p>}</div>)}</details>
    </section>}
    {!task && step && <div className="web-notice" role={step.status === 'verified' ? 'status' : 'alert'}>
      {statusHeading[step.status] && <strong>{statusHeading[step.status]} · </strong>}{step.message}
      {step.fields.length > 0 && <ul className="mt-2 list-disc space-y-1 pl-4">{step.fields.map(field => <li key={field}>{field}</li>)}</ul>}
    </div>}

    {!preview && step?.status !== 'verified' && !busy && error && !platforms.length && <Button variant="outline" onClick={() => { setError(''); setLoaded(value => value + 1) }}>重试</Button>}
    {!task && !preview && platforms.length > 0 && busy !== '正在保存并回读…' && <fieldset className="min-w-0 space-y-4" disabled={Boolean(busy)}>
      <div className="web-heading-help">
        <h3 className="text-sm font-medium">选择平台和经历</h3>
        <HelpTip label="在线经历"><p>选择平台和经历，预览整批差异后开始连续填写。已保存简历中的明确字段会带入，缺失字段会列为待处理。</p><p>需要登录、验证码或网站选项时，在当前招聘窗口处理后继续。本批保存后逐条回读核对，关闭面板或刷新页面后可恢复进度。</p></HelpTip>
      </div>
      <label className="web-field"><span>平台</span><select aria-label="平台" value={platform} onChange={event => {
        setGaps([])
        setPlatform(event.target.value); setSiteEntries([]); setStep(null); setConnection(null); setError('')
        setItems(previous => previous.map(item => ({ ...item, targetId: '' })))
      }}>{platforms.map(entry => <option value={entry.id} key={entry.id}>{entry.name}
        {entry.id === '51job' ? ' · 填写试用' : entry.status === 'read_trial' ? ' · 读取试用' : entry.status === 'edit_trial' ? ' · 更新试用' : entry.status === 'connect' ? ' · 连接' : entry.status === 'unverified' ? ' · 待验证' : ''}
      </option>)}</select></label>
      {site && <p className="flow-muted">{site.message} {site.status === 'unverified' && <a className="flow-link" href={site.url} target="_blank" rel="noreferrer">打开平台</a>}</p>}
      {(site?.status === 'connect' || previews) && <>
        {connection && <p className="web-notice" role="status">{connection.message}</p>}
        <div className="web-actions"><Button onClick={() => void connect()}>
          {connection ? '重新检查' : '打开网站'}
        </Button></div>
      </>}
      {(site?.status === 'trial' || previews) && <>
        <label className="web-field"><span>经历来源</span><select aria-label="经历来源" value={sourceId} onChange={event => chooseSource(event.target.value)}>
          <option value="">手动录入已确认的经历</option>
          {sources.map(source => <option value={source.id} key={source.id}>{source.title}</option>)}
        </select></label>
        {profile&&<div className="web-actions"><span className="flow-muted">{profileDirty?'补充信息待保存':'补充信息已保存'}</span><HelpTip label="经历档案">教育、工作、实习与项目分别保存。补充字段可跨平台复用；检查预览或关闭面板时保存。原简历正文保持原样。</HelpTip>{profileDirty&&<Button variant="ghost" size="sm" onClick={()=>void run('正在保存补充资料…',async()=>{await saveProfile()})}>保存补充信息</Button>}</div>}
        {sourceId && <details className="text-sm"><summary className="cursor-pointer">查看所选简历原文</summary>
          <pre className="web-markdown mt-2">{sources.find(source => source.id === sourceId)?.content}</pre>
        </details>}
        {sourceId && items.length === 0 && <p className="flow-muted">这份简历未识别出独立经历条目。可从原文复制已确认的字段。</p>}
        {gaps.length > 0 && <section className="web-notice" aria-label="集中补齐信息">
          <div className="web-heading-help"><h3>待补信息 · {gaps.length}</h3><HelpTip label="待补信息">填写前一次列出已知缺口。这里补充的字段用于本批同步，原简历正文保持原样；网站下拉选项或登录问题仍需实际核对。</HelpTip></div>
          {gaps.map(gap => { const item = selected[gap.index]; if (!item) return null; const value = item.entry[gap.field];
            return <label key={`${gap.index}-${gap.field}`} className="web-field"><span>{item.entry.name || item.title} · {gap.label}<HelpTip label={gap.label}>{gap.message}</HelpTip></span>
              {gap.field === 'description' ? <textarea rows={4} value={typeof value === 'string' ? value : ''} onChange={e=>updateItem(item.id,{entry:{...item.entry,description:e.target.value}})} />
                : gap.field === 'kind' ? <select value={item.entry.kind} onChange={e=>updateItem(item.id,{entry:{...item.entry,kind:e.target.value as ExperienceEntry['kind']}})}><option value="">请选择</option>{Object.entries(kindLabels).map(([k,v])=><option key={k} value={k}>{v}</option>)}</select>
                : <input value={typeof value === 'string' ? value : ''} onChange={e=>updateItem(item.id,{entry:{...item.entry,[gap.field]:e.target.value}})} />}
            </label> })}
        </section>}
        <div>
          {items.map(item => <article key={item.id} className="border-b border-border py-3">
            <div className="flex items-start justify-between gap-3">
              <label className="flex min-w-0 items-start gap-2 text-sm"><input className="mt-1" type="checkbox" checked={item.selected} onChange={event => updateItem(item.id, { selected: event.target.checked })} />
                <span className="break-words">{item.entry.name || item.title}{item.entry.simulated ? ' · 模拟' : ''}</span>
              </label>
              <button className="flow-link shrink-0" type="button" onClick={() => setItems(previous => previous.filter(row => row.id !== item.id))}>移除</button>
            </div>
            {item.selected && <details className="ml-5 mt-2 text-sm" open={item.expanded ?? false} onToggle={event => updateItem(item.id, { expanded: event.currentTarget.open })}>
              <summary className="cursor-pointer">核对字段</summary>
              <EntryFields platform={platform} entry={item.entry} onChange={entry => updateItem(item.id, { entry, targetId: entry.kind === item.entry.kind ? item.targetId : '' })} />
              {siteEntries.some(row => canMatch(platform, item.entry.kind, row.entry.kind)) && <label className="web-field">
                <span>对应网站条目</span>
                <select value={item.targetId} onChange={event => updateItem(item.id, { targetId: event.target.value })}>
                  <option value="">自动匹配</option>
                  {(site?.status !== 'edit_trial' || platform === '51job') && <option value="__distinct">同名但另一期经历</option>}
                  {siteEntries.filter(row => canMatch(platform, item.entry.kind, row.entry.kind)).map(row => <option key={row.id} value={row.id}>
                    {row.entry.name} · {row.entry.role} · {row.entry.start}–{row.entry.end}{row.entry.kind !== item.entry.kind ? ' · 网站当前标为工作经历' : ''}
                  </option>)}
                </select>
              </label>}
            </details>}
          </article>)}
        </div>
        <div className="web-actions">
          <Button variant="outline" onClick={() => setItems(previous => [...previous, {
            id: Math.max(0, ...previous.map(item => item.id)) + 1, title: '新经历', entry: emptyEntry(), selected: true, targetId: '', expanded: true,
          }])}>录入经历</Button>
          <Button disabled={!selected.length || selected.length > 100} onClick={() => void read()}>{gaps.length ? '重新检查' : '检查并预览'}{selected.length ? `（${selected.length}）` : ''}</Button>
        </div>
        {selected.length > 100 && <p className="flow-muted">每次最多读取 100 条所选经历。</p>}
      </>}
    </fieldset>}

    {!task && preview && preview.status !== 'ready' && <div>
      <p className="web-notice" role="status"><strong>{statusHeading[preview.status] || '已暂停'} · </strong>{preview.message}</p>
      <div className="web-actions">
        <Button variant="outline" disabled={Boolean(busy)} onClick={resetPreview}>返回</Button>
        <Button disabled={Boolean(busy)} onClick={() => void read()}>重新读取</Button>
      </div>
    </div>}

    {!task && preview?.status === 'ready' && <div>
      <div className="web-heading-help">
        <h3 className="text-sm font-medium">{active === null ? '预览变更' : '核对待保存的变更'}</h3>
        <HelpTip label="预览变更"><p>已有相同内容会跳过。遇到同名但不同日期的条目，可返回并指定网站上的对应条目。</p></HelpTip>
      </div>
      {preview.resumeLabel && <p className="flow-muted mt-2">当前简历 · {preview.resumeLabel}</p>}
      {preview.message && <p className="flow-muted mt-2">{preview.message}</p>}
      {active === null && <details className="mt-3 text-sm"><summary className="cursor-pointer">网站已有经历（{preview.existing.length}）</summary>
        <ul className="mt-2 space-y-1 pl-4">{preview.existing.map(row => <li key={row.id}>{row.entry.name} · {row.entry.role} · {row.entry.start}–{row.entry.end}</li>)}</ul>
      </details>}
      {(current ? [current] : preview.changes).map(change => <article key={change.index} className="my-4 border-b border-border pb-4">
        <h4 className="mb-2 text-sm font-medium">{actionLabel[change.action]} · {change.after?.name || selected[change.index]?.title || '所选经历'}</h4>
        {change.message && <p className="flow-muted">{change.message}</p>}
        {(change.action === 'ADD' || change.action === 'UPDATE') && change.after && <>
          <FieldDiff before={change.before?.entry} after={change.after} priorIndustry={step?.priorIndustry} />
          {active === null && preview.token && <Button size="sm" variant="outline" className="mt-3" disabled={Boolean(busy)} onClick={() => void execute('stage', change.index)}>填写此项</Button>}
        </>}
      </article>)}
      {ready && current && <label className="flex items-start gap-2 text-sm">
        <input type="checkbox" className="mt-1" checked={authorized} disabled={Boolean(busy)} onChange={event => setAuthorized(event.target.checked)} />
        <span>我已核对这条变更，同意保存到真实网站。</span>
      </label>}
      <div className="web-actions">
        <Button variant="outline" disabled={Boolean(busy)} onClick={() => void goBack()}>{active === null ? '返回' : '取消本次填写'}</Button>
        {active === null && preview.changes.some(change => change.action === 'ADD' || change.action === 'UPDATE') && <Button disabled={Boolean(busy)} onClick={() => void startBatch()}>开始连续填写（{preview.changes.filter(change => change.action === 'ADD' || change.action === 'UPDATE').length}项）</Button>}
        {current && (step?.status === 'needs_input' || step?.status === 'stale_form') && <Button disabled={Boolean(busy)} onClick={() => void execute('recheck', current.index)}>重新核对表单</Button>}
        {current && ready && <Button disabled={!authorized || Boolean(busy)} onClick={() => void execute('save', current.index)}>保存并核对</Button>}
      </div>
    </div>}
  </SidePanel>
}

function canMatch(platform: string, source: ExperienceEntry['kind'], current: ExperienceEntry['kind']) {
  return source === current || ['boss','51job','zhilian'].includes(platform) && source === 'INTERNSHIP' && current === 'WORK'
}

function EntryFields({ platform, entry, onChange }: { platform: string; entry: ExperienceEntry; onChange: (entry: ExperienceEntry) => void }) {
  const project = entry.kind === 'PROJECT'
  const education = entry.kind === 'EDUCATION'
  const yearOnly = education && platform === 'boss'
  function field(key: 'name' | 'role' | 'start' | 'end' | 'industry' | 'degree' | 'major' | 'educationType', label: string, maxLength: number, placeholder?: string) {
    return <label className="web-field"><span>{label}</span>
      <input maxLength={maxLength} value={entry[key] || ''} placeholder={placeholder} onChange={event => onChange({ ...entry, [key]: event.target.value })} />
    </label>
  }
  return <div className="mt-3">
    <label className="web-field"><span>经历类型</span><select value={entry.kind} onChange={event => onChange({ ...entry, kind: event.target.value as ExperienceEntry['kind'] })}>
      <option value="">请选择</option>
      {Object.entries(kindLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
    </select></label>
    {field('name', education ? '学校名称' : project ? '项目名称' : '公司名称', education ? 100 : project ? 50 : 46)}
    {education ? <>{field('degree', '学历', 20)}{field('major', '专业', 100)}{field('educationType', '就读形式（沿用网站原值）', 30)}</> : field('role', project ? ['51job', 'zhilian'].includes(platform) ? '项目角色（网站无独立栏）' : '项目角色' : '职位名称',
      project && platform === 'boss' ? 12 : 120)}
    <div className="grid grid-cols-2 gap-3">
      {field('start', education ? yearOnly ? '入学年份' : '入学年月' : '开始年月', 12, yearOnly ? 'YYYY' : 'YYYY-MM')}
      {field('end', education ? yearOnly ? '毕业年份' : '毕业年月' : '结束年月', 12, yearOnly ? 'YYYY 或至今' : 'YYYY-MM 或至今')}
    </div>
    {!project && !education && field('industry', platform === '51job' ? '所属行业（选填）' : '所属行业（新增时必填）', 120)}
    <label className="web-field"><span>{education ? '在校经历' : project ? '项目描述' : '工作内容'}</span>
      <textarea rows={4} maxLength={3000} value={entry.description} onChange={event => onChange({ ...entry, description: event.target.value })} />
    </label>
    {!education && <label className="web-field"><span>业绩（选填）</span>
      <textarea rows={2} maxLength={1000} value={entry.achievement} onChange={event => onChange({ ...entry, achievement: event.target.value })} />
    </label>}
    <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={entry.simulated}
      disabled={entry.simulated} onChange={() => onChange({ ...entry, simulated: true })} />模拟材料</label>
  </div>
}

function FieldDiff({ before, after, priorIndustry }: { before?: ExperienceEntry; after: ExperienceEntry; priorIndustry?: string | null }) {
  const project = after.kind === 'PROJECT'
  const education = after.kind === 'EDUCATION'
  const fields: Array<[ReactNode, keyof ExperienceEntry]> = [
    ['类型', 'kind'], [education ? '学校名称' : project ? '项目名称' : '公司名称', 'name'],
    ['开始年月', 'start'], ['结束年月', 'end'], ['描述', 'description'], ['业绩', 'achievement'],
  ]
  if (education) fields.push(['学历', 'degree'], ['专业', 'major'], ['就读形式', 'educationType'])
  else fields.push([project ? '项目角色' : '职位名称', 'role'])
  if (!project && !education && after.industry) fields.push(['所属行业', 'industry'])
  return <dl className="space-y-2 text-sm">{fields.map(([label, key]) => {
    const newValue = key === 'kind' && after.kind ? kindLabels[after.kind] : String(after[key] || '—')
    const oldValue = key === 'industry' && before ? priorIndustry ?? '待打开表单核对' :
      key === 'kind' && before?.kind ? kindLabels[before.kind] : String(before?.[key] || '—')
    return <div className="grid grid-cols-[90px_minmax(0,1fr)] gap-2" key={key}><dt className="text-muted-foreground">{label}</dt>
      <dd className="whitespace-pre-wrap break-words">
        {before && oldValue !== newValue && <><span className="sr-only">网站当前值</span><del className="text-muted-foreground">{oldValue}</del>{'\n'}<span className="sr-only">拟写入</span></>}
        {newValue}
      </dd></div>
  })}</dl>
}
