import { spawnSync } from 'node:child_process'
import { createRequire } from 'node:module'
import './pdf-editor-assets.mjs'

const require = createRequire(import.meta.url)
const result = spawnSync(process.execPath, [require.resolve('next/dist/bin/next'), 'build'], {
  stdio: 'inherit', windowsHide: true, env: { ...process.env, NEXT_PUBLIC_API_BASE: '' },
})
if (result.error) throw result.error
process.exitCode = result.status ?? 1
