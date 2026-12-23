const fs = require('node:fs')
const path = require('node:path')
const net = require('node:net')
const os = require('node:os')
const { spawn } = require('node:child_process')
const { once } = require('node:events')
const { createUiServer, isBackendHealthy, initializeDataDirectory, backendRuntime } = require('./runtime.cjs')
const { startResearch } = require('./research.cjs')
const { resolveCodex } = require('./codex.cjs')
const { createPublicAccess } = require('./public-access.cjs')
const { createWebControl, requestWebShutdown } = require('./web-control.cjs')
const { resolveDataDirectory, dataRegistry, runtimeId, assertBackendWorkspace } = require('./workspace.cjs')
async function freePort() {
  const server = net.createServer().listen(0, '127.0.0.1')
  await once(server, 'listening')
  const port = server.address().port
  await new Promise(resolve => server.close(resolve))
  return port
}
async function startWeb(options = {}) {
  const root = path.resolve(__dirname, '..')
  const serverMode = options.serverMode === true
  const sourceMode = options.sourceMode === true
  if (serverMode && sourceMode) throw new Error('请选择源码启动或已打包服务启动')
  const release = path.resolve(options.release || (serverMode ? root : path.join(__dirname, 'release', 'GetJobs-workbench-local')))
  const resources = path.join(release, 'resources')
  const settingsFile = options.settingsFile || process.env.GETJOBS_SETTINGS || path.join(release, 'GetJobs.local.json')
  const settings = fs.existsSync(settingsFile) ? JSON.parse(fs.readFileSync(settingsFile, 'utf8')) : {}
  const dataDirectory = resolveDataDirectory({ explicit: options.dataDirectory || process.env.GETJOBS_DATA_DIRECTORY || settings.dataDirectory,
    fallback: serverMode ? path.join(release, 'data') : path.join(path.dirname(dataRegistry()), 'data'),
    legacy: sourceMode ? root : path.join(release, 'data'), remember: !serverMode && !options.smoke })
  const uiPort = options.uiPort ?? Number(process.env.GETJOBS_UI_PORT ?? settings.uiPort ?? 8787)
  const port = options.backendPort ?? settings.backendPort ?? (serverMode ? await freePort() : 19527)
  const isolated = Boolean(options.workspace)
  if (isolated && (!serverMode || !options.dataDirectory)) throw new Error('独立工作区需要服务模式与单独的数据目录')
  const publicOrigin = isolated ? options.workspace.origin : serverMode ? process.env.GETJOBS_PUBLIC_ORIGIN : undefined
  if (publicOrigin && (new URL(publicOrigin).origin !== publicOrigin || !/^https:\/\//.test(publicOrigin))) throw new Error('GETJOBS_PUBLIC_ORIGIN 需要填写 HTTPS 源，不带路径或结尾斜杠')
  const accessConfig = serverMode ? process.env.GETJOBS_PUBLIC_ACCESS_CONFIG : undefined
  const publicAccess = isolated ? createPublicAccess({ ...options.workspace, basePath: '', enforce: true }) : accessConfig ? createPublicAccess(JSON.parse(fs.readFileSync(accessConfig, 'utf8'))) : undefined
  if (!Number.isInteger(port) || port < 1 || port > 65535 || !Number.isInteger(uiPort) || uiPort < 0 || uiPort > 65535) throw new Error('服务端口无效')
  if (uiPort === port) throw new Error('界面与后端需要不同端口')
  const codex = isolated ? undefined : options.codex || resolveCodex(settings.researchCodexExecutable)
  let backend, research, uiServer, sourceRuntimeDirectory
  const origin = 'http://127.0.0.1:' + port
  async function close() {
    if (uiServer?.listening) { uiServer.closeAllConnections(); await new Promise(resolve => uiServer.close(resolve)) }
    if (research) await research.close()
    if (backend?.pid && backend.exitCode === null && backend.signalCode === null) {
      const exited = once(backend, 'exit')
      backend.stdin.end()
      const timer = setTimeout(() => backend.kill(), 15000)
      await exited; clearTimeout(timer)
    }
    if (sourceRuntimeDirectory && (!backend?.pid || backend.exitCode !== null || backend.signalCode !== null)) {
      fs.unlinkSync(path.join(sourceRuntimeDirectory, 'getjobs.jar'))
      fs.rmdirSync(sourceRuntimeDirectory)
      sourceRuntimeDirectory = undefined
    }
  }
  try {
    const builtJar = sourceMode ? path.join(root, 'build', 'libs', 'get_jobs-' + require('./package.json').version + '.jar') : path.join(resources, 'backend', 'getjobs.jar')
    const identity = runtimeId(builtJar)
    const backendAlreadyRunning = await isBackendHealthy(origin)
    if (serverMode && backendAlreadyRunning) throw new Error('服务端后端端口已被另一个 Get Jobs 使用')
    if (backendAlreadyRunning) await assertBackendWorkspace(origin, dataDirectory, identity)
    if (!backendAlreadyRunning) {
      const template = sourceMode ? path.join(__dirname, 'getjobs.db.template') : path.join(resources, 'backend', 'getjobs.db.template')
      const driver = sourceMode ? path.join(root, 'build', 'patchright-driver') : path.join(resources, 'backend', 'patchright-driver')
      let jar = sourceMode ? path.join(root, 'build', 'libs', 'get_jobs-' + require('./package.json').version + '.jar') : path.join(resources, 'backend', 'getjobs.jar')
      if (sourceMode && !fs.existsSync(jar)) throw new Error('请先构建简历后端，缺少 ' + jar)
      if (sourceMode) {
        // Keep a running backend independent of the next Gradle build overwriting build/libs.
        sourceRuntimeDirectory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-web-runtime-'))
        const stagedJar = path.join(sourceRuntimeDirectory, 'getjobs.jar')
        fs.copyFileSync(jar, stagedJar)
        jar = stagedJar
      }
      initializeDataDirectory(dataDirectory, template)
      const runtime = serverMode || sourceMode ? { java: process.env.GETJOBS_JAVA || 'java', node: process.execPath, temporaryDirectory: os.tmpdir() } : backendRuntime(resources)
      const log = fs.openSync(path.join(dataDirectory, 'web-backend.log'), 'a')
      const env = { ...process.env, PLAYWRIGHT_NODEJS_PATH: runtime.node }
      if (isolated) {
        for (const key of Object.keys(env)) {
          if (/^(GETJOBS_(?!TESSERACT$)|CODEX_|OPENAI_|SPRING_|GROK_|ANTHROPIC_|MINIMAX_|JAVA_TOOL_OPTIONS|JDK_JAVA_OPTIONS|_JAVA_OPTIONS)/i.test(key)) delete env[key]
        }
        env.HOME = env.USERPROFILE = dataDirectory
        env.CODEX_HOME = path.join(dataDirectory, '.codex')
        env.GROK_HOME = path.join(dataDirectory, '.grok')
      }
      backend = spawn(runtime.java, [
        '-Dfile.encoding=UTF-8', '-Djdk.net.unixdomain.tmpdir=' + runtime.temporaryDirectory,
        '-Dgetjobs.runtime.id=' + identity,
        ...(isolated ? ['-Duser.home=' + dataDirectory] : []),
        ...(!isolated && process.env.GETJOBS_BROWSER_DEBUG === '1' ? ['-Dgetjobs.browser.debug=true'] : []),
        '-Dgetjobs.boss.daily-success-limit=' + (settings.bossDailySuccessLimit ?? 0),
        '-Dgetjobs.boss.daily-start-hour=' + (settings.bossDailyStartHour ?? 0),
        '-Dgetjobs.boss.schedule-from=' + (settings.bossScheduleFrom ?? '1970-01-01'),
        ...(codex ? ['-Dgetjobs.research.codex-executable=' + codex] : []),
        ...(options.smoke ? ['-Dgetjobs.smoke-test=true'] : []),
        ...(serverMode ? ['-Dgetjobs.playwright-on-startup=false'] : []),
        '-Dplaywright.cli.dir=' + driver,
        '-Dgetjobs.open-browser=false', '-Dgetjobs.desktop=true',
        '-jar', jar,
        '--server.address=127.0.0.1', '--server.port=' + port,
      ], { cwd: dataDirectory, windowsHide: true, stdio: ['pipe', log, log], env })
      fs.closeSync(log)
      backend.stdin.on('error', () => {})
      let startupError
      backend.on('error', error => { startupError = error })
      const deadline = Date.now() + 120000
      while (!await isBackendHealthy(origin)) {
        if (startupError || backend.exitCode !== null || backend.signalCode !== null || Date.now() > deadline) throw new Error('后端启动失败，请检查 ' + path.join(dataDirectory, 'web-backend.log'))
        await new Promise(resolve => setTimeout(resolve, 500))
      }
    }
    if (!isolated && options.research !== false && (sourceMode || serverMode || process.platform === 'win32')) {
      const python = serverMode || sourceMode ? process.env.GETJOBS_PYTHON || (process.platform === 'win32' ? 'python' : 'python3') : undefined
      research = await startResearch(resources, dataDirectory, codex, python, sourceMode ? path.join(__dirname, 'research') : undefined)
    }
    const uiDirectory = options.uiDirectory || (serverMode ? path.join(resources, 'ui') : path.join(root, 'front', 'out'))
    uiServer = createUiServer(uiDirectory, origin, research?.origin, dataDirectory, publicOrigin, publicAccess, isolated)
    uiServer.listen(uiPort, '127.0.0.1'); await once(uiServer, 'listening')
    return { origin: 'http://127.0.0.1:' + uiServer.address().port, backendOrigin: origin, dataDirectory, close }
  } catch (error) { await close(); throw error }
}
if (require.main === module) {
  const stop = process.argv.includes('--stop')
  const operation = stop ? requestWebShutdown(resolveDataDirectory({ explicit: process.env.GETJOBS_DATA_DIRECTORY,
    fallback: path.join(__dirname, '..'), legacy: path.join(__dirname, '..'), remember: false, reuseRegistered: !process.argv.includes('--server') }))
    : startWeb({ serverMode: process.argv.includes('--server'), sourceMode: process.argv.includes('--source') })
  operation.then(server => {
    if (stop) { console.log('Get Jobs 已正常退出'); return }
    console.log('Get Jobs Web: ' + server.origin)
    let closing = false
    const control = createWebControl(server.dataDirectory, close)
    async function close() {
      if (closing) return
      closing = true
      try { await server.close(); control.close(); process.exitCode = 0 }
      catch (error) { closing = false; console.error('正常退出未完成：' + error.message); throw error }
    }
    process.once('SIGINT', close); process.once('SIGTERM', close)
  }).catch(error => { console.error(error.message); process.exitCode = 1 })
}
module.exports = { startWeb, freePort, resolveCodex }
