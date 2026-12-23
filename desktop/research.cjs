const fs = require('node:fs')
const path = require('node:path')
const { spawn } = require('node:child_process')
const { once } = require('node:events')

async function startResearch(resources, dataDirectory, codex, python, source = path.join(resources, 'research')) {
  const directory = path.join(dataDirectory, 'research')
  fs.mkdirSync(directory, { recursive: true })
  for (const name of ['panel.py', 'research.py', 'company_directory.py', 'reference_material.json', 'capability_library.json', 'industry_catalog.json']) {
    fs.copyFileSync(path.join(source, name), path.join(directory, name))
  }
  const executable = python || (process.platform === 'win32'
    ? path.join(resources, 'backend', 'python', 'python.exe') : 'python3')
  const log = fs.openSync(path.join(directory, 'panel.log'), 'a')
  const child = spawn(executable, ['-X', 'utf8', '-u', path.join(directory, 'panel.py'), '--port', '0'], {
    cwd: directory, windowsHide: true, stdio: ['pipe', 'pipe', log],
    env: { ...process.env,
      GETJOBS_COMPANY_DIRECTORY: process.env.GETJOBS_COMPANY_DIRECTORY || path.join(dataDirectory, 'companies-house-export'),
      ...(codex ? { GETJOBS_RESEARCH_CODEX: codex } : {}) },
  })
  fs.closeSync(log)
  let output = ''
  const origin = await new Promise((resolve, reject) => {
    const timer = setTimeout(() => { child.kill(); reject(new Error('经历生成器启动超时')) }, 15000)
    child.once('error', error => { clearTimeout(timer); reject(error) })
    child.once('exit', () => { clearTimeout(timer); reject(new Error('经历生成器启动失败，请查看 research/panel.log')) })
    child.stdout.on('data', data => {
      output += data.toString()
      const match = output.match(/^http:\/\/127\.0\.0\.1:\d+/m)
      if (match) { clearTimeout(timer); resolve(match[0]) }
    })
  })
  return {
    origin,
    async close() {
      if (child.exitCode !== null || child.signalCode !== null) return
      const exited = once(child, 'exit')
      if (process.platform === 'win32') {
        const killer = spawn('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'],
          { windowsHide: true, stdio: 'ignore' })
        await once(killer, 'exit')
      } else { child.kill('SIGTERM') }
      await exited
    },
  }
}

module.exports = { startResearch }
