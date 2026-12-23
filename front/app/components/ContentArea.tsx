'use client'
import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react'
import Link from 'next/link'
import { usePathname, useRouter } from 'next/navigation'
import { ArrowLeft, Menu, ChevronRight } from 'lucide-react'
import { publicPath } from '@/lib/api'

type WorkspaceLocation = { step?: string; label?: string; backHref?: string }
type BrowserNavigation = { currentEntry: { index: number } | null; entries(): { url: string | null }[] }
const defaultLocation: WorkspaceLocation = {}
const WorkspaceLocationContext = createContext<((location: WorkspaceLocation) => void) | null>(null)
const backState = 'getjobsWorkspaceBack'
const viewState = 'getjobsWorkspaceView'

export function useWorkspaceLocation(step: string, label?: string, backHref?: string) {
  const update = useContext(WorkspaceLocationContext)
  useEffect(() => {
    update?.({ step, label, backHref })
    return () => update?.(defaultLocation)
  }, [update, step, label, backHref])
}

export function openWorkspaceView(href: string) {
  window.history.pushState({ [backState]: true, [viewState]: true }, '', publicPath(href))
}

export function closeWorkspaceView(href: string) {
  const canReturn = canReturnInWorkspace()
  if (window.history.state?.[viewState] && canReturn) window.history.back()
  else window.history.replaceState({ [backState]: canReturn }, '', publicPath(href))
}

function isWorkspacePage(href?: string | null) {
  if (!href) return false
  const base = publicPath('')
  const target = new URL(href, window.location.origin)
  return target.origin === window.location.origin && target.href !== window.location.href
    && (target.pathname === base || target.pathname.startsWith(base + '/'))
    && !/^\/(?:access|api|research|_next)(?:\/|$)/.test(target.pathname.slice(base.length))
}

function canReturnInWorkspace() {
  const navigation = (window as Window & { navigation?: BrowserNavigation }).navigation
  if (navigation?.currentEntry) return isWorkspacePage(navigation.entries()[navigation.currentEntry.index - 1]?.url)
  return window.history.state?.[backState] === true
}

export default function ContentArea({ children, onMenu }: { children: ReactNode; onMenu?: () => void }) {
  const path = usePathname()
  const router = useRouter()
  const [location, setLocation] = useState(defaultLocation)
  const lastEntry = useRef<{ length: number; canReturn: boolean } | null>(null)
  useEffect(() => {
    const { state, length } = window.history
    const previous = lastEntry.current
    const canReturn = typeof state?.[backState] === 'boolean' ? state[backState]
      : previous ? length > previous.length || previous.canReturn : isWorkspacePage(document.referrer)
    if (state?.[backState] !== canReturn) window.history.replaceState({ ...state, [backState]: canReturn }, '')
    lastEntry.current = { length, canReturn }
  }, [path])
  const workspace = path === '/resume' ? location : defaultLocation
  const activeStep = workspace.step
  const label = workspace.label ?? (path === '/' ? '工作台' : path === '/resume/templates' ? '简历模板库'
    : path.startsWith('/resume/editor') ? '原稿编辑' : path.startsWith('/resume') ? '简历工作台'
    : path === '/references' ? '实习经历参考' : path === '/jobs' ? '岗位' : path === '/applications' ? '投递'
      : path.endsWith('/analysis') ? '投递记录' : ['/connections','/boss','/liepin','/51job','/zhilian','/linkedin'].some(p => path.startsWith(p)) ? '平台连接与管理'
        : path.includes('config') || path === '/settings' ? '设置' : '简历')
  return <WorkspaceLocationContext.Provider value={setLocation}>
    <main className={`app-content ${path.startsWith('/resume/editor') ? 'app-content-editor' : ''}`} id="workspace-main">
      <header className="web-topbar"><nav className="web-breadcrumb" aria-label="当前位置">
        <button type="button" className="web-mobile-menu" onClick={onMenu} aria-label="展开主导航"><Menu size={19} aria-hidden="true" /></button>
        {path !== '/' && <><Link href={workspace.backHref ?? '/'} replace onNavigate={event => {
          if (canReturnInWorkspace()) { event.preventDefault(); router.back() }
        }}><ArrowLeft size={15} aria-hidden="true" />返回</Link><ChevronRight size={14} aria-hidden="true" /></>}
        <span aria-current={activeStep ? undefined : 'page'}>{label}</span>
        {activeStep && <><ChevronRight size={14} aria-hidden="true" /><span aria-current="step">{activeStep}</span></>}
      </nav></header>
      <div className="app-content-inner">{children}</div>
    </main>
  </WorkspaceLocationContext.Provider>
}
