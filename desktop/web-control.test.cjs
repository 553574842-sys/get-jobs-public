const test = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { createWebControl, requestWebShutdown } = require('./web-control.cjs')

test('normal shutdown runs the owning launcher cleanup and removes its control files', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-control-test-'))
  let calls = 0
  const control = createWebControl(dir, async () => { calls++ })
  try { await requestWebShutdown(dir, 3000); assert.equal(calls, 1) }
  finally { control.close(); fs.rmdirSync(dir) }
})

test('an invalid request cannot close the launcher; legacy launchers are reported explicitly', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-control-test-'))
  let calls = 0
  const control = createWebControl(dir, async () => { calls++ })
  const request = path.join(dir, '.getjobs-web-request.json')
  try {
    fs.writeFileSync(request, JSON.stringify({ token: 'invalid', action: 'shutdown' }))
    await new Promise(resolve => setTimeout(resolve, 400))
    assert.equal(calls, 0)
    fs.unlinkSync(request); control.close()
    await assert.rejects(requestWebShutdown(dir, 100), /手动退出旧版一次/)
  } finally { control.close(); fs.rmdirSync(dir) }
})
