import { ReactNode } from 'react'
import HelpTip from '@/components/ui/help-tip'

export default function PageHeader({ icon, title, subtitle, actions }: {
  icon: ReactNode
  title: string
  subtitle?: string
  iconClass?: string
  accentBgClass?: string
  actions?: ReactNode
}) {
  return <header className="app-page-header">
    <div className="app-page-heading">
      <span className="app-page-icon" aria-hidden="true">{icon}</span>
      <div className="web-heading-help"><h1>{title}</h1>{subtitle && <HelpTip label={title}>{subtitle}</HelpTip>}</div>
    </div>
    {actions && <div className="app-page-actions">{actions}</div>}
  </header>
}
