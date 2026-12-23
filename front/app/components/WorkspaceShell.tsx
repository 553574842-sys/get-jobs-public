'use client'

import { useEffect, useState, type ReactNode } from 'react'
import Sidebar from './Sidebar'
import ContentArea from './ContentArea'

export default function WorkspaceShell({ children }: { children: ReactNode }) {
  const [menuOpen, setMenuOpen] = useState(false)
  useEffect(() => {
    if (!menuOpen) return
    const previous = document.body.style.overflow
    document.body.style.overflow = 'hidden'
    const close = (event: KeyboardEvent) => { if (event.key === 'Escape') setMenuOpen(false) }
    window.addEventListener('keydown', close)
    return () => { document.body.style.overflow = previous; window.removeEventListener('keydown', close) }
  }, [menuOpen])
  return <div className={`app-shell flex min-h-screen ${menuOpen ? 'web-menu-open' : ''}`}>
    {menuOpen && <button className="web-menu-backdrop" aria-label="收起主导航" onClick={() => setMenuOpen(false)} />}
    <Sidebar onNavigate={() => setMenuOpen(false)} />
    <ContentArea onMenu={() => setMenuOpen(value => !value)}>{children}</ContentArea>
  </div>
}
