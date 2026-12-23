'use client'

import { useEffect } from 'react'
import { useRouter } from 'next/navigation'

export default function ConnectionsRedirect() {
 const router = useRouter()
 useEffect(() => { router.replace('/applications?tools=1') }, [router])
 return <p role="status">正在打开平台管理…</p>
}
