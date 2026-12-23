'use client'

import { useRef, useState } from 'react'
import Image from 'next/image'
import { ImagePlus, X } from 'lucide-react'
import { Button } from '@/components/ui/button'
import styles from './resume-templates.module.css'

export default function ResumePhotoControl({ photo, disabled, onChange }: {
  photo?: string | null
  disabled: boolean
  onChange: (photo: string | null) => Promise<void>
}) {
  const input = useRef<HTMLInputElement>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  async function upload(file?: File) {
    if (!file) return
    setError('')
    if (!['image/jpeg', 'image/png'].includes(file.type) || file.size > 5 * 1024 * 1024) {
      setError('请选择 5 MB 以内的 JPG 或 PNG 图片。'); return
    }
    setLoading(true)
    const url = URL.createObjectURL(file)
    try {
      const image = new window.Image()
      image.src = url
      await image.decode()
      if (!image.naturalWidth || !image.naturalHeight || image.naturalWidth * image.naturalHeight > 25_000_000) throw new Error('图片尺寸过大，请换一张照片。')
      const scale = Math.min(1, 480 / image.naturalWidth, 640 / image.naturalHeight)
      const canvas = document.createElement('canvas')
      canvas.width = Math.max(1, Math.round(image.naturalWidth * scale))
      canvas.height = Math.max(1, Math.round(image.naturalHeight * scale))
      const context = canvas.getContext('2d')
      if (!context) throw new Error('无法读取照片，请重试。')
      context.fillStyle = '#fff'; context.fillRect(0, 0, canvas.width, canvas.height)
      context.drawImage(image, 0, 0, canvas.width, canvas.height)
      await onChange(canvas.toDataURL('image/jpeg', .88))
    } catch (reason) { setError(reason instanceof Error ? reason.message : '照片读取失败，请重新选择。') }
    finally { URL.revokeObjectURL(url); setLoading(false); if (input.current) input.current.value = '' }
  }
  return <div className={styles.photoControl}>
    <div className={styles.photoRow}>
      {photo && <Image src={photo} width={48} height={64} unoptimized className={styles.photoThumb} alt="当前简历证件照" />}
      <span>证件照<span className={styles.optional}>可选</span></span>
      <input ref={input} type="file" accept="image/jpeg,image/png" aria-label="上传证件照" hidden disabled={disabled || loading} onChange={event => void upload(event.target.files?.[0])} />
      <Button type="button" variant="outline" size="sm" disabled={disabled || loading} onClick={() => input.current?.click()}><ImagePlus size={15} aria-hidden="true" />{loading ? '正在保存…' : photo ? '更换照片' : '添加照片'}</Button>
      {photo && <Button type="button" variant="ghost" size="icon" aria-label="移除证件照" disabled={disabled || loading} onClick={() => void onChange(null)}><X size={16} aria-hidden="true" /></Button>}
    </div>
    {error && <p role="alert" className={styles.photoError}>{error}</p>}
  </div>
}
