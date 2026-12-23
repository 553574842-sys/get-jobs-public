'use client'

import { useEffect } from 'react'
import { useRouter } from 'next/navigation'

export default function ConfigurationRedirect() {
  const router = useRouter()
  useEffect(() => { router.replace('/settings#model') }, [router])
  return <p role="status">正在打开设置…</p>
}
