'use client'

import dynamic from 'next/dynamic'

const PdfEditor = dynamic(() => import('./PdfEditor'), { ssr: false, loading: () => <p role="status">正在载入 PDF 工作台…</p> })

export default function PdfEditorPage() {
  return <PdfEditor />
}
