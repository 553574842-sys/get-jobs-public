const { test } = require('node:test')
const assert = require('node:assert/strict')
const { once } = require('node:events')
const http = require('node:http')
const fs = require('node:fs')
const os = require('node:os')
const path = require('node:path')
const { createUiServer, isBackendHealthy, initializeDataDirectory, backendRuntime } = require('./runtime.cjs')

test('PDF drafts persist across UI server ports and reject foreign writes', async t => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-pdf-draft-'))
  const start = async () => {
    const server = createUiServer(directory, 'http://127.0.0.1:1', undefined, directory)
    server.listen(0, '127.0.0.1'); await once(server, 'listening')
    t.after(() => { server.closeAllConnections(); server.close() })
    return `http://127.0.0.1:${server.address().port}`
  }
  t.after(() => { assert.ok(path.resolve(directory).startsWith(path.join(os.tmpdir(), 'getjobs-pdf-draft-'))); fs.rmSync(directory, { recursive: true, force: true }) })
  const first = await start(), pdf = Buffer.from('%PDF-1.7\nfixture').toString('base64')
  const body = JSON.stringify({ name: '中文简历.pdf', page: 0, original: pdf, edited: pdf, updatedAt: Date.now() })
  assert.equal((await fetch(first + '/api/pdf-editor/draft')).status, 404)
  assert.equal((await fetch(first + '/api/pdf-editor/draft', { method: 'PUT', headers: { Origin: 'https://example.com', 'Content-Type': 'application/json' }, body })).status, 403)
  assert.equal((await fetch(first + '/api/pdf-editor/draft', { method: 'PUT', headers: { Origin: first, 'Content-Type': 'application/json' }, body })).status, 200)
  const second = await start()
  assert.deepEqual(await (await fetch(second + '/api/pdf-editor/draft')).json(), JSON.parse(body))
  assert.equal((await fetch(second + '/api/pdf-editor/draft', { method: 'PUT', headers: { Origin: second, 'Content-Type': 'application/json' }, body: JSON.stringify({ ...JSON.parse(body), original: 'invalid' }) })).status, 400)
  assert.deepEqual(await (await fetch(second + '/api/pdf-editor/draft')).json(), JSON.parse(body))
})

test('Mac runtime uses POSIX executables and a real temporary directory; Windows paths stay compatible', () => {
  const resources = path.join(os.tmpdir(), 'GetJobs resources')
  const mac = backendRuntime(resources, 'darwin')
  assert.equal(mac.java, path.join(resources, 'backend', 'runtime', 'bin', 'java'))
  assert.equal(mac.node, path.join(resources, 'backend', 'node'))
  assert.equal(mac.browser, path.join(resources, 'backend', 'browser', 'Google Chrome for Testing.app', 'Contents', 'MacOS', 'Google Chrome for Testing'))
  assert.equal(mac.temporaryDirectory, os.tmpdir())
  const windows = backendRuntime(resources, 'win32')
  assert.equal(windows.java, path.join(resources, 'backend', 'runtime', 'bin', 'java.exe'))
  assert.equal(windows.node, path.join(resources, 'backend', 'node.exe'))
  assert.equal(windows.browser, null)
  assert.equal(windows.temporaryDirectory, path.win32.join(process.env.SystemRoot || 'C:\\Windows', 'Temp'))
})

test('candidates route is proxied to the research service with its query string', async t => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-candidates-'))
  fs.writeFileSync(path.join(directory, 'experience.html'), '<h1>研究</h1>')
  const research = http.createServer((request, response) => {
    response.setHeader('Content-Type', 'application/json')
    response.end(JSON.stringify({ path: request.url, origin: request.headers.origin }))
  })
  research.listen(0, '127.0.0.1')
  await once(research, 'listening')
  const researchOrigin = `http://127.0.0.1:${research.address().port}`
  const server = createUiServer(directory, 'http://127.0.0.1:1', researchOrigin)
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  const origin = `http://127.0.0.1:${server.address().port}`
  t.after(() => {
    server.closeAllConnections(); server.close()
    research.closeAllConnections(); research.close()
    fs.rmSync(directory, { recursive: true, force: true })
  })
  const result = await (await fetch(origin + '/research/candidates?role=AI&start=2024-09&end=2025-09')).json()
  assert.equal(result.path, '/research/candidates?role=AI&start=2024-09&end=2025-09')
  assert.equal(result.origin, researchOrigin)
  assert.match(await (await fetch(origin + '/experience.html')).text(), /研究/)
})

test('research runtime copies the directory modules and leaves the export in the data directory', () => {
  const source = fs.readFileSync(path.join(__dirname, 'research.cjs'), 'utf8')
  const modules = ['company_directory.py', 'reference_material.json', 'panel.py', 'research.py']
  for (const name of modules) assert.ok(source.includes(name), name)
  assert.match(source, /GETJOBS_COMPANY_DIRECTORY/)
  const build = fs.readFileSync(path.join(__dirname, 'build.mjs'), 'utf8')
  for (const name of modules) assert.ok(build.includes(`'${name}'`), name)
  assert.match(build, /path\.join\(resources, 'research'\)/)
})

test('static routing, POST forwarding, streaming and data preservation', async t => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'getjobs-desktop-'))
  fs.writeFileSync(path.join(directory, 'index.html'), '<h1>Get Jobs</h1>')
  fs.writeFileSync(path.join(directory, 'boss.html'), '<h1>Boss</h1>')
  fs.writeFileSync(path.join(directory, 'seed'), 'empty database')
  const backend = http.createServer((request, response) => {
    if (request.url === '/research/company-reference') { response.end(request.headers.origin); return }
    if (request.url === '/api/health') { response.setHeader('Content-Type', 'application/json'); response.end('{"status":"UP","service":"GetJobs"}'); return }
    if (request.url === '/api/stream') { response.writeHead(200, { 'Content-Type': 'text/event-stream' }); response.write('data: ready\n\n'); return }
    request.pipe(response)
  })
  backend.listen(0, '127.0.0.1')
  await once(backend, 'listening')
  const backendOrigin = `http://127.0.0.1:${backend.address().port}`
  const server = createUiServer(directory, backendOrigin, backendOrigin)
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  const origin = `http://127.0.0.1:${server.address().port}`
  t.after(() => {
    server.closeAllConnections(); server.close()
    backend.closeAllConnections(); backend.close()
    // This is an absolute, newly created task-specific temporary directory.
    assert.ok(directory.startsWith(path.join(os.tmpdir(), 'getjobs-desktop-')))
    fs.rmSync(directory, { recursive: true, force: true })
  })
  assert.equal(await isBackendHealthy(backendOrigin), true)
  assert.match(await (await fetch(origin + '/')).text(), /Get Jobs/)
  assert.match(await (await fetch(origin + '/boss')).text(), /Boss/)
  assert.equal((await fetch(origin + '/missing')).status, 404)
  assert.equal((await fetch(origin + '/research/company-reference', { method: 'POST', headers: { Origin: 'https://example.com' }, body: '{}' })).status, 403)
  assert.equal(await (await fetch(origin + '/research/company-reference', { method: 'POST', headers: { Origin: origin }, body: '{}' })).text(), backendOrigin)
  assert.equal((await fetch(origin + '/%5c..%5csecret')).status, 403)
  assert.equal(await (await fetch(origin + '/api/config', { method: 'POST', body: '{"setting":"test"}' })).text(), '{"setting":"test"}')
  const stream = await fetch(origin + '/api/stream', { signal: AbortSignal.timeout(2000) })
  const reader = stream.body.getReader()
  assert.match(new TextDecoder().decode((await reader.read()).value), /data: ready/)
  await reader.cancel()
  initializeDataDirectory(path.join(directory, 'data'), path.join(directory, 'seed'))
  const database = path.join(directory, 'data', 'db', 'getjobs.db')
  fs.writeFileSync(database, 'personal config')
  initializeDataDirectory(path.join(directory, 'data'), path.join(directory, 'seed'))
  assert.equal(fs.readFileSync(database, 'utf8'), 'personal config')
})
