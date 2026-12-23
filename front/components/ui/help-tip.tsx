'use client'

import { useId, useState, type CSSProperties, type ReactNode } from 'react'
import { CircleHelp, X } from 'lucide-react'

export default function HelpTip({ label, children }: { label: string; children: ReactNode }) {
  const id = useId()
  const name = label.endsWith('说明') ? label : `${label}说明`
  const [open, setOpen] = useState(false)
  const [position, setPosition] = useState<CSSProperties>({ left: 16, top: 16 })
  return <>
    <button className="web-help-trigger" type="button" popoverTarget={id} aria-label={name} aria-expanded={open}
      onClick={event => {
        const rect = event.currentTarget.getBoundingClientRect()
        const left = Math.max(12, Math.min(rect.left, window.innerWidth - 340))
        setPosition(rect.bottom > window.innerHeight - 260
          ? { left, bottom: Math.max(12, window.innerHeight - rect.top + 8), top: 'auto' }
          : { left, top: rect.bottom + 8, bottom: 'auto' })
      }}><CircleHelp size={16} aria-hidden="true" /></button>
    <div id={id} popover="auto" role="dialog" aria-label={name} className="web-help-popover" style={position}
      onToggle={event => setOpen(event.newState === 'open')}>
      <div className="web-help-title"><strong>{label}</strong><button type="button" popoverTarget={id} popoverTargetAction="hide" aria-label={`关闭${name}`}><X size={14} aria-hidden="true" /></button></div>
      <div className="web-help-content">{children}</div>
    </div>
  </>
}
