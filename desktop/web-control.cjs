const fs = require('node:fs')
const path = require('node:path')
const crypto = require('node:crypto')

// A local launcher can request its own normal shutdown without terminating arbitrary processes.
function createWebControl(directory, onShutdown) {
  const instancePath = path.join(directory, '.getjobs-web-instance.json')
  const requestPath = path.join(directory, '.getjobs-web-request.json')
  const token = crypto.randomBytes(32).toString('hex')
  fs.writeFileSync(instancePath, JSON.stringify({ pid: process.pid, token }), { mode: 0o600 })
  let closing = false
  const read = filename => { try { return JSON.parse(fs.readFileSync(filename, 'utf8')) } catch { return null } }
  const control = {
    close() {
      fs.unwatchFile(requestPath, check)
      for (const filename of [instancePath, requestPath]) {
        if (read(filename)?.token === token) fs.unlinkSync(filename)
      }
    },
  }
  async function check() {
    const request = read(requestPath)
    if (closing || request?.token !== token || request.action !== 'shutdown') return
    closing = true
    try { await onShutdown(); control.close() }
    catch { closing = false; if (read(requestPath)?.token === token) fs.unlinkSync(requestPath) }
  }
  fs.watchFile(requestPath, { interval: 250, persistent: false }, check)
  return control
}

async function requestWebShutdown(directory, timeoutMs = 30_000) {
  const instancePath = path.join(directory, '.getjobs-web-instance.json')
  let instance
  try { instance = JSON.parse(fs.readFileSync(instancePath, 'utf8')) }
  catch { throw new Error('当前后台未启用正常退出接口，请手动退出旧版一次，再启动新版。') }
  if (!/^[a-f0-9]{64}$/.test(instance.token || '')) throw new Error('Get Jobs 后台标识无效，未发送退出请求。')
  fs.writeFileSync(path.join(directory, '.getjobs-web-request.json'), JSON.stringify({ token: instance.token, action: 'shutdown' }), { mode: 0o600 })
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (!fs.existsSync(instancePath)) return
    let current
    try { current = JSON.parse(fs.readFileSync(instancePath, 'utf8')) }
    catch (error) { if (error.code === 'ENOENT') return; throw error }
    if (current.token !== instance.token) throw new Error('后台实例已更换，未关闭新实例。')
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  throw new Error('Get Jobs 尚未完成正常退出，请检查当前任务；没有强制结束进程。')
}

module.exports = { createWebControl, requestWebShutdown }
