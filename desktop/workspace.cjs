const fs = require('node:fs')
const path = require('node:path')
const os = require('node:os')
const crypto = require('node:crypto')

function dataRegistry() {
  const base = process.platform === 'win32' ? process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming')
    : process.platform === 'darwin' ? path.join(os.homedir(), 'Library', 'Application Support') : process.env.XDG_CONFIG_HOME || path.join(os.homedir(), '.config')
  return path.join(base, 'GetJobs', 'data-location.json')
}
function hasWorkspace(directory) { return Boolean(directory && fs.existsSync(path.join(directory, 'db', 'getjobs.db'))) }
function resolveDataDirectory({ explicit, fallback, legacy, registry = dataRegistry(), remember = true, reuseRegistered = remember }) {
  let saved
  if (reuseRegistered && !explicit && fs.existsSync(registry)) {
    saved = JSON.parse(fs.readFileSync(registry, 'utf8')).dataDirectory
    if (typeof saved !== 'string' || !path.isAbsolute(saved) || !fs.existsSync(saved))
      throw new Error('已保存的数据目录不可用，请恢复原目录或用 dataDirectory 指定已有资料，避免创建另一套登录信息。')
  }
  const selected = path.resolve(explicit || saved || (hasWorkspace(fallback) ? fallback : hasWorkspace(legacy) ? legacy : fallback))
  if (remember) {
    fs.mkdirSync(selected, { recursive: true })
    fs.mkdirSync(path.dirname(registry), { recursive: true })
    const temporary = registry + '.' + process.pid + '.tmp'
    fs.writeFileSync(temporary, JSON.stringify({ dataDirectory: selected }, null, 2))
    fs.renameSync(temporary, registry)
  }
  return selected
}
function runtimeId(jar) { return crypto.createHash('sha256').update(fs.readFileSync(jar)).digest('hex') }
function sameDirectory(left, right) {
  const normalize = value => { const resolved = path.resolve(value); return process.platform === 'win32' ? resolved.toLowerCase() : resolved }
  return typeof left === 'string' && typeof right === 'string' && normalize(left) === normalize(right)
}
async function assertBackendWorkspace(origin, directory, identity) {
  let current
  try {
    const response = await fetch(origin + '/api/runtime', { headers: { 'X-GetJobs-Workspace': '1' }, signal: AbortSignal.timeout(2000) })
    if (!response.ok) throw new Error('unidentified')
    current = await response.json()
  } catch { throw new Error('当前端口由无法核对版本的旧服务占用，请关闭旧版后重新启动；登录资料会保留。') }
  if (!sameDirectory(current.dataDirectory, directory)) throw new Error('当前服务使用了另一份数据目录，请关闭该服务后重试；没有切换账号或覆盖资料。')
  if (current.runtimeId !== identity) throw new Error('当前服务运行的是另一版程序，请关闭旧版后重试；登录资料会保留。')
  return current
}
module.exports = { resolveDataDirectory, dataRegistry, runtimeId, assertBackendWorkspace, sameDirectory }
