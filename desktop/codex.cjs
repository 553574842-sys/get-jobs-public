const fs = require('node:fs')
const path = require('node:path')
const { spawnSync } = require('node:child_process')

// Keep valid user choices; recover an executable path invalidated by an app update.
function resolveCodex(configured) {
  if (typeof configured === 'string' && path.isAbsolute(configured) && fs.existsSync(configured)) return configured
  const found = spawnSync(process.platform === 'win32' ? 'where.exe' : 'which', ['codex'], { encoding: 'utf8', windowsHide: true })
  return (found.stdout || '').split(/\r?\n/).find(value => path.isAbsolute(value) && fs.existsSync(value))
}
module.exports = { resolveCodex }
