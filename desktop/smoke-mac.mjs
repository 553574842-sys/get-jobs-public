// Exercise the actual packaged Electron -> Java -> Node -> browser chain offline.
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import net from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { once } from 'node:events'
import { setTimeout as delay } from 'node:timers/promises'

if (process.platform !== 'darwin' || process.arch !== 'arm64') throw new Error('Mac smoke test requires Apple Silicon macOS')
const app = path.resolve(process.argv[2])
const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-mac-smoke-'))
const socket = net.createServer()
socket.listen(0, '127.0.0.1')
await once(socket, 'listening')
const port = socket.address().port
await new Promise(resolve => socket.close(resolve))
const settings = path.join(directory, 'GetJobs.local.json')
fs.writeFileSync(settings, JSON.stringify({ backendPort: port, dataDirectory: path.join(directory, 'data') }))
const backendOrigin = `http://127.0.0.1:${port}`
const child = spawn(path.join(app, 'Contents/MacOS/GetJobs'), [], {
  env: { ...process.env, GETJOBS_SETTINGS: settings, GETJOBS_SMOKE_TEST: '1' },
  stdio: ['ignore', 'pipe', 'pipe'],
})
let output = '', launchError
child.stdout.on('data', data => { output += data; output = output.slice(-20000) })
child.stderr.resume()
child.on('error', error => { launchError = error })
const exited = once(child, 'exit').catch(() => {})
async function healthy() {
  try {
    const response = await fetch(`${backendOrigin}/api/health`, { signal: AbortSignal.timeout(1500) })
    const result = await response.json()
    return result.status === 'UP' && result.service === 'GetJobs'
  } catch { return false }
}
let success = false
try {
  const deadline = Date.now() + 150000
  let uiOrigin
  while (Date.now() < deadline) {
    if (launchError || child.exitCode !== null || child.signalCode !== null) throw new Error('Packaged app exited during startup')
    uiOrigin = output.match(/GETJOBS_SMOKE_READY (http:\/\/127\.0\.0\.1:\d+)/)?.[1]
    const logFile = path.join(directory, 'data', 'desktop-backend.log')
    const browserReady = fs.existsSync(logFile) && fs.readFileSync(logFile, 'utf8').includes('GETJOBS_BROWSER_SMOKE_READY')
    if (uiOrigin && browserReady && await healthy()) break
    await delay(500)
  }
  assert.ok(uiOrigin, 'Desktop renderer never became ready')
  assert.ok(await healthy(), 'Backend did not become healthy')
  assert.match(fs.readFileSync(path.join(directory, 'data', 'desktop-backend.log'), 'utf8'), /GETJOBS_BROWSER_SMOKE_READY/)
  const response = await fetch(`${uiOrigin}/env-config`, { signal: AbortSignal.timeout(5000) })
  assert.equal(response.status, 200)
  assert.match(await response.text(), /<html/)
  const configResponse = await fetch(`${uiOrigin}/api/boss/config`, { signal: AbortSignal.timeout(5000) })
  assert.equal(configResponse.status, 200)
  const data = await configResponse.json()
  assert.ok(data.options.city.length > 0, 'SQLite dictionaries were not readable')
  assert.ok(!data.config.sayHi && !data.config.keywords, 'Fresh install contained personal config')
  assert.ok(data.config.enableAi !== 1 && data.config.allowRepeatChat !== 1)
  assert.ok(fs.statSync(path.join(directory, 'data', 'db', 'getjobs.db')).size > 0)
  success = true
} finally {
  if (child.exitCode === null && child.signalCode === null) child.kill('SIGTERM')
  const stopped = await Promise.race([exited.then(() => true), delay(20000, undefined, { ref: false }).then(() => false)])
  if (!stopped) child.kill('SIGKILL')
  const deadline = Date.now() + 10000
  while (await healthy() && Date.now() < deadline) await delay(300)
  assert.ok(!await healthy(), 'Owned backend remained running after desktop exit')
  if (stopped) fs.rmSync(directory, { recursive: true, force: true })
  assert.ok(stopped, 'Desktop did not exit cleanly')
}
if (success) console.log('MAC_SMOKE_PASSED: fresh data, rendered UI, SQLite, bundled Java/Node/browser and clean shutdown; no recruiting sites opened.')
