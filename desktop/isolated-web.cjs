// One HTTPS host, loopback listener and Java runtime per explicitly provisioned workspace.
const fs = require('node:fs')
const path = require('node:path')
const { startWeb, freePort } = require('./web.cjs')
const { createPublicAccess } = require('./public-access.cjs')

async function startIsolatedWeb(file) {
  if (!file || !path.isAbsolute(file)) throw new Error('请提供工作区配置文件的绝对路径')
  const { root, users } = JSON.parse(fs.readFileSync(file, 'utf8'))
  if (!Array.isArray(users) || !users.length || !path.isAbsolute(root)) throw new Error('工作区根目录或用户清单无效')
  const used = new Set()
  const unique = value => {
    if (used.has(value)) throw new Error('不同工作区不能共用 ID、域名、端口、访问密钥或会话密钥')
    used.add(value)
  }
  for (const user of users) {
    if (!/^[a-z][a-z0-9-]{0,47}$/.test(user.id) || typeof user.id !== 'string' ||
      !Number.isInteger(user.port) || user.port < 1024 || user.port > 65535 ||
      typeof user.accessKeyHash !== 'string' || typeof user.sessionSecret !== 'string')
      throw new Error('独立工作区配置无效')
    createPublicAccess({ ...user, basePath: '', enforce: true })
    unique('id:' + user.id)
    unique('host:' + new URL(user.origin).hostname)
    unique(user.port)
    unique(user.accessKeyHash)
    unique(user.sessionSecret)
  }
  fs.mkdirSync(root, { recursive: true, mode: 0o700 })
  const base = fs.realpathSync(root)
  const servers = []
  async function close() { await Promise.all(servers.map(server => server.close())) }
  try {
    for (const user of users) {
      const directory = path.join(base, user.id)
      if (!fs.existsSync(directory)) fs.mkdirSync(directory, { mode: 0o700 })
      if (!fs.lstatSync(directory).isDirectory() || fs.realpathSync(directory) !== directory)
        throw new Error('工作区必须是独立的实际目录')
      const owner = path.join(directory, '.workspace-origin')
      if (!fs.existsSync(owner) && fs.readdirSync(directory).length === 0)
        fs.writeFileSync(owner, user.origin, { flag: 'wx', mode: 0o600 })
      if (!fs.existsSync(owner) || fs.readFileSync(owner, 'utf8') !== user.origin)
        throw new Error('工作区与域名不匹配，不会接管已有个人目录')
      let backendPort
      do { backendPort = await freePort() } while (used.has(backendPort))
      unique(backendPort)
      servers.push(await startWeb({ serverMode: true, dataDirectory: directory,
        workspace: user, uiPort: user.port, backendPort, research: false }))
    }
    return { close }
  } catch (error) {
    await close()
    throw error
  }
}

if (require.main === module) {
  startIsolatedWeb(process.env.GETJOBS_WORKSPACES_CONFIG).then(server => {
    let closing = false
    const close = () => {
      if (!closing) {
        closing = true
        server.close().catch(error => { console.error(error.message); process.exitCode = 1 })
      }
    }
    process.once('SIGINT', close)
    process.once('SIGTERM', close)
  }).catch(error => { console.error(error.message); process.exitCode = 1 })
}
module.exports = { startIsolatedWeb }
