'use client'

import { useEffect, useRef, type ReactNode } from 'react'
import { X } from 'lucide-react'

export default function SidePanel({ open, title, children, onClose, wide = false, footer }: {
  open: boolean; title: string; children: ReactNode; onClose: () => void; wide?: boolean; footer?: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const dialog = ref.current
    if (!dialog) return
    if (!open) { if (dialog.open) dialog.close(); return }
    const previous = document.activeElement as HTMLElement | null
    const overflow = document.body.style.overflow
    dialog.showModal(); document.body.style.overflow = 'hidden'
    return () => { if (dialog.open) dialog.close(); document.body.style.overflow = overflow; if (previous?.isConnected) previous.focus() }
  }, [open])
  return <dialog ref={ref} className={`flow-sheet ${wide ? 'flow-sheet-wide' : ''}`} aria-label={title}
    onCancel={event => { event.preventDefault(); onClose() }}
    onClick={event => { if (event.target !== event.currentTarget) return; const rect = event.currentTarget.getBoundingClientRect(); if (event.clientX < rect.left || event.clientX > rect.right) onClose() }}>
    <header className="flow-sheet-head"><h2>{title}</h2><button type="button" onClick={onClose} aria-label={`关闭${title}`}><X size={18} /></button></header>
    <div className="flow-sheet-body">{children}</div>
    {footer && <footer className="flow-sheet-foot">{footer}</footer>}
  </dialog>
}
