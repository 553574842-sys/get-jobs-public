import { publicPath } from '@/lib/api'
import templatePreviews from './resume-template-previews.json'

export type ResumeLayout = { template: string; fontSize: number; lineHeight: number; photo?: string | null }
export const DEFAULT_LAYOUT: ResumeLayout = { template: 'standard', fontSize: 10.5, lineHeight: 1.65 }
export type ResumeTemplate = {
  id: string; name: string; group: string; layout: string; header: string; heading: string
  accent: string; banner: string
}

export function templatePreviewImage(template: string) {
  const files: Record<string, string> = templatePreviews
  const file = Object.hasOwn(files, template) ? files[template] : ''
  return file ? publicPath(`/resume-template-previews/${file}`) : null
}
