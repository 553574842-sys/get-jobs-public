const { app, BrowserWindow, dialog, shell, nativeTheme } = require('electron')
const { spawn } = require('node:child_process')
const { once } = require('node:events')
const fs = require('node:fs')
const path = require('node:path')
const { createUiServer, isBackendHealthy, initializeDataDirectory, backendRuntime } = require('./runtime.cjs')
const { startResearch } = require('./research.cjs')
const { resolveCodex } = require('./codex.cjs')
const { resolveDataDirectory, runtimeId, assertBackendWorkspace } = require('./workspace.cjs')

app.setName('GetJobs')
const smokeTest = process.env.GETJOBS_SMOKE_TEST === '1'
if (smokeTest && process.env.GETJOBS_SETTINGS) app.setPath('userData', path.dirname(process.env.GETJOBS_SETTINGS))
if (smokeTest) process.on('SIGTERM', () => app.quit())
if (process.platform === 'win32') app.setAppUserModelId('com.getjobs.desktop')
const resources = app.isPackaged ? process.resourcesPath : path.join(__dirname, 'release', 'GetJobs', 'resources')
let window, backend, uiServer, research
let closing = false

if (!app.requestSingleInstanceLock()) app.quit()
else {
  app.on('second-instance', () => {
    if (window?.isMinimized()) window.restore()
    window?.show()
    window?.focus()
  })
  app.whenReady().then(start).catch(async error => {
    if (closing) return
    await dialog.showMessageBox(window, { type: 'error', title: 'Get Jobs', message: '启动失败', detail: error.message, buttons: ['关闭'] })
    app.quit()
  })
}

async function start() {
  window = new BrowserWindow({
    title: 'Get Jobs', width: 1440, height: 940, minWidth: 860, minHeight: 640,
    backgroundColor: nativeTheme.shouldUseDarkColors ? '#18181a' : '#f5f5f7',
    autoHideMenuBar: true, show: false,
    icon: path.join(resources, 'app-icon.png'),
    webPreferences: { nodeIntegration: false, contextIsolation: true, sandbox: true, spellcheck: false },
  })
  window.removeMenu()
  window.webContents.session.setPermissionRequestHandler((_contents, _permission, callback) => callback(false))
  window.webContents.session.setPermissionCheckHandler(() => false)
  window.on('closed', () => { window = null; app.quit() })
  await window.loadFile(path.join(__dirname, 'loading.html'))
  if (!(smokeTest && process.env.GETJOBS_HEADLESS_SMOKE === '1')) window.show()

  const settingsFile = process.env.GETJOBS_SETTINGS || path.join(
    process.platform === 'darwin' ? app.getPath('userData') : path.dirname(app.getPath('exe')),
    'GetJobs.local.json',
  )
  const settings = fs.existsSync(settingsFile) ? JSON.parse(fs.readFileSync(settingsFile, 'utf8')) : {}
  const port = settings.backendPort ?? 19527
  const dailyLimit = settings.bossDailySuccessLimit ?? 0
  const dailyStartHour = settings.bossDailyStartHour ?? 0
  const scheduleFrom = settings.bossScheduleFrom ?? '1970-01-01'
  if (settings.researchCodexExecutable !== undefined && (typeof settings.researchCodexExecutable !== 'string' || !path.isAbsolute(settings.researchCodexExecutable))) throw new Error('研究案例的 Codex 路径无效。')
  const researchCodex = resolveCodex(settings.researchCodexExecutable)
  if (!Number.isInteger(dailyLimit) || dailyLimit < 0 || !Number.isInteger(dailyStartHour) || dailyStartHour < 0 || dailyStartHour > 23 || !/^\d{4}-\d{2}-\d{2}$/.test(scheduleFrom)) throw new Error('Boss每日投递设置无效。')
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('后端端口设置无效。')
  const backendOrigin = `http://127.0.0.1:${port}`
  const dataDirectory = resolveDataDirectory({ explicit: process.env.GETJOBS_DATA_DIRECTORY || settings.dataDirectory,
    fallback: path.join(app.getPath('userData'), 'data'), legacy: path.join(path.dirname(app.getPath('exe')), 'data'), remember: !smokeTest })
  const identity = runtimeId(path.join(resources, 'backend', 'getjobs.jar'))
  const backendAlreadyRunning = await isBackendHealthy(backendOrigin)
  if (backendAlreadyRunning) await assertBackendWorkspace(backendOrigin, dataDirectory, identity)
  if (!backendAlreadyRunning) {
    initializeDataDirectory(dataDirectory, path.join(resources, 'backend', 'getjobs.db.template'))
    const logFile = path.join(dataDirectory, 'desktop-backend.log')
    const log = fs.openSync(logFile, 'a')
    const runtime = backendRuntime(resources)
    try {
      if (runtime.browser) fs.accessSync(runtime.browser, fs.constants.X_OK)
      backend = spawn(runtime.java, [
        '-Dfile.encoding=UTF-8', `-Djdk.net.unixdomain.tmpdir=${runtime.temporaryDirectory}`,
        `-Dgetjobs.runtime.id=${identity}`,
        `-Dgetjobs.boss.daily-success-limit=${dailyLimit}`, `-Dgetjobs.boss.daily-start-hour=${dailyStartHour}`,
        `-Dgetjobs.boss.schedule-from=${scheduleFrom}`,
        ...(researchCodex ? [`-Dgetjobs.research.codex-executable=${researchCodex}`] : []),
        ...(runtime.browser ? [`-Dgetjobs.browser.executable=${runtime.browser}`] : []),
        ...(smokeTest ? ['-Dgetjobs.smoke-test=true'] : []),
        `-Dplaywright.cli.dir=${path.join(resources, 'backend', 'patchright-driver')}`,
        '-Dgetjobs.open-browser=false', '-Dgetjobs.desktop=true',
        '-jar', path.join(resources, 'backend', 'getjobs.jar'),
        '--server.address=127.0.0.1', `--server.port=${port}`,
      ], {
        cwd: dataDirectory, windowsHide: true, detached: process.platform !== 'win32', stdio: ['pipe', log, log],
        env: { ...process.env, PLAYWRIGHT_NODEJS_PATH: runtime.node },
      })
    } finally { fs.closeSync(log) }
    backend.stdin.on('error', () => {})
    let startupError
    backend.on('error', error => { startupError = error })
    const deadline = Date.now() + 120000
    while (!await isBackendHealthy(backendOrigin)) {
      if (closing) return
      if (startupError || backend.exitCode !== null || backend.signalCode !== null || Date.now() > deadline) {
        throw new Error(`后端未能启动，请检查 ${logFile}${startupError ? '\n' + startupError.message : ''}`)
      }
      await new Promise(resolve => setTimeout(resolve, 500))
    }
  }
  if (closing) return
  if (process.platform === 'win32') research = await startResearch(resources, dataDirectory, researchCodex)
  if (closing) { if (research) await research.close(); return }
  uiServer = createUiServer(path.join(resources, 'ui'), backendOrigin, research?.origin, dataDirectory)
  uiServer.listen(0, '127.0.0.1')
  await once(uiServer, 'listening')
  const origin = `http://127.0.0.1:${uiServer.address().port}`
  const external = url => {
    try { if (['https:', 'http:'].includes(new URL(url).protocol)) shell.openExternal(url) } catch {}
  }
  window.webContents.on('will-navigate', (event, url) => {
    if (new URL(url).origin !== origin) { event.preventDefault(); external(url) }
  })
  window.webContents.setWindowOpenHandler(({ url }) => {
    if (new URL(url).origin === origin) window.loadURL(url)
    else external(url)
    return { action: 'deny' }
  })
  window.webContents.on('page-title-updated', event => event.preventDefault())
  await window.loadURL(`${origin}${process.platform === 'darwin' && !smokeTest ? '/boss' : '/env-config'}`)
  if (smokeTest) {
    const rendered = await window.webContents.executeJavaScript("document.readyState !== 'loading' && document.body.innerText.length > 20")
    if (!rendered) throw new Error('Desktop renderer did not become ready')
    console.log(`GETJOBS_SMOKE_READY ${origin}`)
  }
}

app.on('before-quit', event => {
  if (closing) return
  event.preventDefault()
  closing = true
  cleanup().finally(() => app.exit(app.exitCode || 0))
})

async function cleanup() {
  if (uiServer) { uiServer.closeAllConnections(); uiServer.close() }
  if (research) await research.close()
  if (!backend?.pid || backend.exitCode !== null || backend.signalCode !== null) return
  // Only terminate a backend started by this window. Existing services stay running.
  const exited = once(backend, 'exit')
  backend.stdin.end('shutdown\n')
  const stopped = await Promise.race([
    exited.then(() => true), new Promise(resolve => setTimeout(() => resolve(false), 10000)),
  ])
  if (!stopped) {
    if (backend.exitCode !== null || backend.signalCode !== null) return
    if (process.platform === 'win32') {
      const killer = spawn('taskkill.exe', ['/PID', String(backend.pid), '/T', '/F'], { windowsHide: true, stdio: 'ignore' })
      await once(killer, 'exit')
    } else {
      // The detached POSIX process group belongs only to this window's backend.
      try { process.kill(-backend.pid, 'SIGKILL') }
      catch (error) { if (error.code !== 'ESRCH') throw error }
    }
  }
}
