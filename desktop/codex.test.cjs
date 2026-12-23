const assert = require('node:assert/strict')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { test } = require('node:test')
const { resolveCodex } = require('./codex.cjs')

test('preserves an existing absolute user executable choice', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-codex-test-'))
  const executable = path.join(directory, 'custom-codex.exe')
  fs.writeFileSync(executable, '')
  assert.equal(resolveCodex(executable), executable)
  fs.unlinkSync(executable); fs.rmdirSync(directory)
})
test('a stale configured path uses the same installed fallback as an unconfigured path', () => {
  assert.equal(resolveCodex(path.join(os.tmpdir(), 'missing-getjobs-codex', 'codex.exe')), resolveCodex())
})
