'use client'

import Link from 'next/link'
import { usePathname } from 'next/navigation'
import { House, Search, ListChecks, Settings } from 'lucide-react'

export default function Sidebar({ onNavigate }: { onNavigate?: () => void }) {
  const path = usePathname()
  const active = path === '/' || path === '/references' || path.startsWith('/resume') ? '/' : path === '/jobs' ? '/jobs'
    : path.includes('config') || path === '/settings' ? '/settings' : '/applications'
  return <aside className="app-sidebar">
    <Link className="app-brand" href="/" onClick={onNavigate} aria-label="Get Jobs 工作台">
      <span className="app-mark" aria-hidden="true"><span className="app-logo" /></span>
      <div className="web-brand-name"><h1>Get Jobs</h1><p>求职工作空间</p></div>
    </Link>
    <nav className="app-navigation" aria-label="主导航">
      {[{ href: '/', label: '工作台', Icon: House }, { href: '/jobs', label: '岗位', Icon: Search }, { href: '/applications', label: '投递', Icon: ListChecks }].map(({ href, label, Icon }) => <Link key={href} href={href} title={label} onClick={onNavigate} className={`app-nav-item ${active === href ? 'is-active' : ''}`} aria-current={active === href ? 'page' : undefined}><Icon size={19} aria-hidden="true" /><span>{label}</span></Link>)}
    </nav>
    <div className="app-sidebar-footer"><Link href="/settings" title="设置" onClick={onNavigate} className={`app-nav-item ${active === '/settings' ? 'is-active' : ''}`} aria-current={active === '/settings' ? 'page' : undefined}><Settings size={19} aria-hidden="true" /><span>设置</span></Link><span className="app-version">本机工作区</span></div>
  </aside>
}
