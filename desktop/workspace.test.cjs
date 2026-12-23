const { test } = require('node:test')
const assert = require('node:assert/strict')
const fs = require('node:fs'), path = require('node:path'), os = require('node:os'), http = require('node:http')
const { once } = require('node:events')
const { resolveDataDirectory, assertBackendWorkspace } = require('./workspace.cjs')
function fixture(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-workspace-'))
  t.after(() => fs.rmSync(root, { recursive: true, force: true }))
  return { root, registry: path.join(root, 'registry.json'), fallback: path.join(root, 'user-data'), legacy: path.join(root, 'source') }
}
test('desktop and source mode reuse the registered legacy workspace without moving it', t => {
  const f = fixture(t); fs.mkdirSync(path.join(f.legacy, 'db'), { recursive: true }); fs.writeFileSync(path.join(f.legacy, 'db/getjobs.db'), 'original')
  assert.equal(resolveDataDirectory(f), f.legacy)
  assert.equal(resolveDataDirectory({ ...f, legacy: path.join(f.root, 'new-release') }), f.legacy)
  assert.equal(fs.readFileSync(path.join(f.legacy, 'db/getjobs.db'), 'utf8'), 'original')
  assert.equal(fs.existsSync(f.fallback), false)
  const saved = fs.readFileSync(f.registry, 'utf8')
  assert.equal(resolveDataDirectory({ ...f, legacy: path.join(f.root, 'other-release'), remember: false, reuseRegistered: true }), f.legacy)
  assert.equal(fs.readFileSync(f.registry, 'utf8'), saved)
})
test('explicit workspace is remembered; smoke and server workspaces leave the registry unchanged', t => {
  const f = fixture(t); assert.equal(resolveDataDirectory({ ...f, explicit: f.legacy }), f.legacy)
  const saved = fs.readFileSync(f.registry, 'utf8')
  assert.equal(resolveDataDirectory({ ...f, explicit: f.fallback, remember: false }), f.fallback)
  assert.equal(fs.readFileSync(f.registry, 'utf8'), saved)
})
test('an unavailable registered workspace never silently becomes a new empty profile', t => {
  const f = fixture(t); fs.writeFileSync(f.registry, JSON.stringify({ dataDirectory: path.join(f.root, 'missing') }))
  assert.throws(() => resolveDataDirectory(f), /目录不可用/)
  assert.equal(fs.existsSync(f.fallback), false)
})
test('an existing backend must match both the workspace and the built program', async t => {
  const f = fixture(t); let value = { dataDirectory: f.fallback, runtimeId: 'current-build' }
  const server = http.createServer((req,res) => { assert.equal(req.headers['x-getjobs-workspace'], '1'); res.setHeader('Content-Type','application/json'); res.end(JSON.stringify(value)) })
  server.listen(0, '127.0.0.1'); await once(server,'listening'); t.after(() => {server.closeAllConnections();server.close()})
  const origin = 'http://127.0.0.1:' + server.address().port
  await assertBackendWorkspace(origin, f.fallback, 'current-build')
  await assert.rejects(assertBackendWorkspace(origin, f.legacy, 'current-build'), /另一份数据目录/)
  await assert.rejects(assertBackendWorkspace(origin, f.fallback, 'new-build'), /另一版程序/)
})
