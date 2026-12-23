'use client'

import { useEffect, useState } from 'react'
import Image from 'next/image'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import { workspaceRequest, type ResumeArtifact } from '@/lib/workspace'

export default function ArtifactPreview({ artifact }: { artifact: ResumeArtifact }) {
  const [result, setResult] = useState<{ id: string; totalPages: number; images: string[]; truncated: boolean } | null>(null)
  const [error, setError] = useState(''), [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController()
    workspaceRequest<{ totalPages: number; images: string[]; truncated: boolean }>(`/api/resumes/artifacts/${artifact.id}/preview`, { signal: controller.signal })
      .then(value => { if (!controller.signal.aborted) { setResult({ ...value, id: artifact.id }); setError('') } })
      .catch(error => { if (!controller.signal.aborted) setError(error.message) })
    return () => controller.abort()
  }, [artifact.id, attempt])
  return <section className="flow-artifact-preview" aria-label="成品文件预览">
    <div className="flow-preview-tools"><span>{artifact.pages} 页 · 已确认文件</span><a target="_blank" rel="noreferrer" href={`${API_BASE}/api/resumes/artifacts/${artifact.id}/pdf`}>打开完整 PDF</a></div>
    {error ? <p role="alert">{error}<Button variant="ghost" size="sm" onClick={() => setAttempt(value => value + 1)}>重试预览</Button></p>
      : result?.id === artifact.id ? <>{result.images.map((image,index) => <figure key={index}><Image unoptimized src={image} alt={`成品第 ${index + 1} 页`} width={992} height={1403} /><figcaption>第 {index + 1} / {result.totalPages} 页</figcaption></figure>)}{result.truncated && <p className="flow-muted">此处展示前 8 页，请打开完整 PDF 核对全部页面。</p>}</>
        : <div className="flow-skeleton" role="status">正在读取实际文件…</div>}
  </section>
}
