import fs from 'node:fs'
import path from 'node:path'
import net from 'node:net'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { fileURLToPath } from 'node:url'
import assert from 'node:assert/strict'

const directory = path.dirname(fileURLToPath(import.meta.url))
const output = path.resolve(process.argv[2] || path.join(directory, '..', 'build', 'desktop-check'))
const settings = process.argv[3] ? path.resolve(process.argv[3]) : path.join(directory, 'release', 'GetJobs', 'GetJobs.local.json')
fs.mkdirSync(output, { recursive: true })
const reservation = net.createServer()
reservation.listen(0, '127.0.0.1')
await once(reservation, 'listening')
const debugPort = reservation.address().port
await new Promise(resolve => reservation.close(resolve))
const errorLog = fs.openSync(path.join(output, 'electron.log'), 'w')
const child = spawn(path.join(directory, 'release', 'GetJobs', 'GetJobs.exe'), [`--remote-debugging-port=${debugPort}`], {
  windowsHide: true, stdio: ['ignore', errorLog, errorLog], env: { ...process.env, GETJOBS_SETTINGS: settings },
})
fs.closeSync(errorLog)
child.on('exit', (code, signal) => console.log('Desktop process exited:', code, signal))
const exit = once(child, 'exit')
const delay = ms => new Promise(resolve => setTimeout(resolve, ms))
let socket
try {
  let target
  const deadline = Date.now() + 150000
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error('Desktop exited before its UI became ready')
    try {
      const targets = await (await fetch(`http://127.0.0.1:${debugPort}/json/list`)).json()
      target = targets.find(item => item.type === 'page' && item.url.startsWith('http://127.0.0.1:'))
      if (target) break
    } catch {}
    await delay(500)
  }
  assert.ok(target, 'Desktop UI should become ready')
  socket = new WebSocket(target.webSocketDebuggerUrl)
  await once(socket, 'open')
  let sequence = 0
  const waiting = new Map()
  socket.addEventListener('close', () => {
    for (const handler of waiting.values()) handler.reject(new Error('Desktop debugger disconnected'))
    waiting.clear()
  })
  socket.addEventListener('message', event => {
    const message = JSON.parse(event.data)
    const handler = waiting.get(message.id)
    if (handler) { waiting.delete(message.id); message.error ? handler.reject(new Error(JSON.stringify(message.error))) : handler.resolve(message.result) }
  })
  const command = (method, params = {}) => new Promise((resolve, reject) => {
    const id = ++sequence
    waiting.set(id, { resolve, reject })
    socket.send(JSON.stringify({ id, method, params }))
  })
  const evaluate = async expression => {
    const result = await command('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
    if (result.exceptionDetails) throw new Error(result.exceptionDetails.text)
    return result.result.value
  }
  const origin = new URL(target.url).origin
  const report = { executable: 'GetJobs.exe', routes: [], checks: [] }
  const capture = async name => {
    const { data } = await command('Page.captureScreenshot', { format: 'png' })
    fs.writeFileSync(path.join(output, name + '.png'), Buffer.from(data, 'base64'))
  }
  await command('Page.enable')
  await command('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'reduce' }] })
  for (const route of ['/env-config', '/ai-config', '/boss', '/liepin', '/51job', '/zhilian', '/boss/analysis', '/51job/analysis', '/zhilian/analysis']) {
    console.log('Checking', route)
    await command('Page.navigate', { url: origin + route })
    let result
    for (let attempt = 0; attempt < 50; attempt++) {
      await delay(120)
      result = await evaluate(`({ path: location.pathname, ready: document.readyState, heading: document.querySelector('main h1')?.textContent, overflow: document.documentElement.scrollWidth > innerWidth, nav: document.querySelectorAll('a[aria-current="page"]').length })`)
      if (result.path === route && result.heading && result.ready === 'complete') break
    }
    if (!result.heading) { await capture('failed-route'); console.log('Route state:', JSON.stringify(result)); console.log('Page error:', await evaluate(`document.body.innerText.slice(-500)`)) }
    assert.ok(result.heading, `${route} has a heading`)
    assert.equal(result.overflow, false, `${route} fits the desktop viewport`)
    assert.equal(result.nav, 1, `${route} has one active navigation item`)
    report.routes.push({ route, heading: result.heading })
    if (route === '/boss') await capture('boss-light')
    if (route === '/liepin') {
      await evaluate(`(() => { const tab = [...document.querySelectorAll('[role="tab"]')].find(e => e.textContent.trim() === '投递分析'); tab.dispatchEvent(new MouseEvent('mousedown', {bubbles: true, button: 0})); tab.click(); })()`)
      await delay(300)
      assert.equal(await evaluate(`document.querySelector('[role="tab"][data-state="active"]').textContent.trim()`), '投递分析')
      report.checks.push('Liepin analytics tab works')
    }
  }
  await command('Page.navigate', { url: origin + '/env-config' })
  await delay(800)
  const health = await evaluate(`fetch('/api/health').then(r => r.json()).then(x => x.status)`)
  assert.equal(health, 'UP')
  report.checks.push('same-origin API proxy healthy')
  const isolation = await evaluate(`({ require: typeof require, process: typeof process, card: getComputedStyle(document.querySelector('.app-card')).backgroundImage, passwordMasked: document.querySelector('#apiKey')?.type === 'password' })`)
  assert.equal(isolation.require, 'undefined')
  assert.equal(isolation.process, 'undefined')
  assert.equal(isolation.card, 'none')
  assert.equal(isolation.passwordMasked, true)
  report.checks.push('renderer isolated; cards flat; API key masked')
  await evaluate(`localStorage.setItem('theme', 'light'); document.documentElement.classList.remove('dark')`)
  await capture('environment-light')
  await evaluate(`document.querySelector('.app-theme-toggle').click()`)
  await delay(250)
  assert.equal(await evaluate(`document.documentElement.classList.contains('dark')`), true)
  await capture('environment-dark')
  report.checks.push('theme toggle works')
  await evaluate(`document.querySelector('.app-theme-toggle').click()`)
  await command('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false })
  await delay(200)
  await capture('environment-narrow')
  const overflow = await evaluate(`({ width: innerWidth, scrollWidth: document.documentElement.scrollWidth, elements: [...document.querySelectorAll('body *')].filter(e => e.getBoundingClientRect().right > innerWidth + 1).slice(0,8).map(e => ({tag: e.tagName, className: String(e.className), right:e.getBoundingClientRect().right})) })`)
  if (overflow.scrollWidth > overflow.width) console.log('Overflow:', JSON.stringify(overflow))
  assert.equal(overflow.scrollWidth > overflow.width, false, 'Narrow viewport has no horizontal overflow')
  report.checks.push('390px responsive layout fits')
  fs.writeFileSync(path.join(output, 'report.json'), JSON.stringify(report, null, 2))
  console.log(JSON.stringify(report))
  await evaluate('window.close()').catch(() => {})
  socket.close()
  const closed = await Promise.race([exit.then(() => true), delay(20000).then(() => false)])
  assert.equal(closed, true, 'Desktop closes and completes backend cleanup')
} catch (error) {
  fs.writeFileSync(path.join(output, 'failure.txt'), error.stack)
  socket?.close()
  if (child.exitCode === null) {
    const killer = spawn('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' })
    await once(killer, 'exit')
  }
  throw error
}
