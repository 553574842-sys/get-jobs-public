const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')
const os = require('node:os')

const contentTypes = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json',
  '.svg': 'image/svg+xml', '.png': 'image/png', '.webp': 'image/webp', '.ico': 'image/x-icon',
  '.woff2': 'font/woff2', '.txt': 'text/plain; charset=utf-8',
  '.wasm': 'application/wasm', '.ttf': 'font/ttf',
}

// Serve the exported UI and proxy API/SSE on one loopback origin.
function createUiServer(uiDirectory, backendOrigin, researchOrigin, dataDirectory, publicOrigin, publicAccess, isolated = false) {
  if (isolated && (!publicAccess || !publicOrigin)) throw new Error('独立工作区缺少身份配置')
  const root = path.resolve(uiDirectory)
  const server = http.createServer((request, response) => {
    let pathname
    try { pathname = decodeURIComponent(new URL(request.url, 'http://localhost').pathname) }
    catch { response.writeHead(400).end(); return }
    if (isolated) {
      const source = request.headers.origin
      if (request.headers.host !== new URL(publicOrigin).host ||
          (source && source !== publicOrigin) ||
          (!['GET', 'HEAD'].includes(request.method) && source !== publicOrigin) ||
          request.headers['sec-fetch-site'] === 'cross-site') {
        response.writeHead(403).end()
        return
      }
    }
    if (publicAccess?.(request, response, pathname)) return
    if (pathname === '/api/pdf-editor/draft' && dataDirectory) {
      servePdfDraft(request, response, path.join(path.resolve(dataDirectory), 'resume-pdf-editor'), publicOrigin)
      return
    }
    const researchRequest = pathname.startsWith('/research/')
    if (researchRequest && !researchOrigin) {
      response.writeHead(503, { 'Content-Type': 'application/json; charset=utf-8' })
      response.end(JSON.stringify({ error: '岗位研究服务尚未启动，请重新打开桌面应用。' }))
      return
    }
    if (researchRequest || pathname === '/api' || pathname.startsWith('/api/') || pathname.startsWith('/actuator/')) {
      if (researchRequest && request.method === 'POST'
          && !isSameOrigin(request, publicOrigin)) {
        response.writeHead(403).end()
        return
      }
      const target = new URL(researchRequest ? researchOrigin : backendOrigin)
      target.pathname = pathname
      target.search = new URL(request.url, 'http://localhost').search
      const headers = { ...request.headers, host: target.host }
      if (researchRequest) headers.origin = researchOrigin
      if (isolated) {
        for (const name of Object.keys(headers)) {
          if (name.startsWith('x-forwarded-') || ['cookie','authorization','forwarded','proxy-authorization'].includes(name)) delete headers[name]
        }
        if (headers.origin) headers.origin = target.origin
      }
      const upstream = http.request(target, {
        method: request.method,
        headers,
      }, result => {
        if (isolated) {
          delete result.headers['set-cookie']
          result.headers['cache-control'] = 'private, no-store'
        }
        response.writeHead(result.statusCode, result.headers)
        result.pipe(response)
      })
      upstream.on('error', () => {
        if (!response.headersSent) response.writeHead(502, { 'Content-Type': 'application/json' })
        response.end(JSON.stringify({ success: false, message: '后端服务暂时不可用' }))
      })
      response.on('close', () => upstream.destroy())
      request.pipe(upstream)
      return
    }
    if (!['GET', 'HEAD'].includes(request.method)) { response.writeHead(405).end(); return }
    const relativePath = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '')
    const candidate = path.resolve(root, relativePath)
    if (!candidate.startsWith(root + path.sep) || pathname.includes('\0') || pathname.includes('\\')) {
      response.writeHead(403).end(); return
    }
    const file = [candidate, candidate + '.html', path.join(candidate, 'index.html')]
      .find(filename => { try { return fs.statSync(filename).isFile() } catch { return false } })
    if (!file) { response.writeHead(404).end(); return }
    response.writeHead(200, {
      'Content-Type': contentTypes[path.extname(file)] || 'application/octet-stream',
      'Cache-Control': 'no-cache',
      'X-Content-Type-Options': 'nosniff',
      'Content-Security-Policy': "default-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; font-src 'self' data:; frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'self'",
    })
    if (request.method === 'HEAD') { response.end(); return }
    const stream = fs.createReadStream(file)
    stream.on('error', () => response.destroy())
    stream.pipe(response)
  })
  return server
}

// The desktop origin uses an ephemeral port. Keep the editable original and
// latest revision in the user's data directory so reopening the EXE recovers it.
function isSameOrigin(request, publicOrigin) {
  const origin = request.headers.origin
  return origin === 'http://' + request.headers.host || Boolean(publicOrigin && origin === publicOrigin)
}

function servePdfDraft(request, response, directory, publicOrigin) {
  const reply = (status, body) => {
    response.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' })
    response.end(JSON.stringify(body))
  }
  const target = path.join(directory, 'draft.json')
  if (request.method === 'GET') {
    fs.readFile(target, (error, bytes) => {
      if (error) { reply(error.code === 'ENOENT' ? 404 : 500, { message: '暂存文件暂时不可读。' }); return }
      response.writeHead(200, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff' })
      response.end(bytes)
    })
    return
  }
  if (request.method !== 'PUT') { reply(405, { message: '不支持的操作。' }); return }
  if (!isSameOrigin(request, publicOrigin) || !String(request.headers['content-type']).startsWith('application/json')) {
    reply(403, { message: '请从工作台保存编辑。' }); return
  }
  const chunks = []; let size = 0, rejected = false
  request.on('data', chunk => {
    size += chunk.length
    if (size > 72 * 1024 * 1024) {
      if (!rejected) { rejected = true; chunks.length = 0; reply(413, { message: '暂存文件过大，请直接导出。' }) }
    } else if (!rejected) chunks.push(chunk)
  })
  request.on('error', () => { rejected = true })
  request.on('end', () => {
    if (rejected) return
    let temporary
    try {
      const value = JSON.parse(Buffer.concat(chunks).toString('utf8'))
      const validPdf = encoded => typeof encoded === 'string' && encoded.length < 36 * 1024 * 1024
        && !/[^A-Za-z0-9+/=]/.test(encoded) && Buffer.from(encoded.slice(0, 1400), 'base64').includes(Buffer.from('%PDF-'))
      if (typeof value.name !== 'string' || value.name.length > 300 || !Number.isInteger(value.page) || value.page < 0 || value.page > 29
        || !Number.isFinite(value.updatedAt) || !validPdf(value.original) || !validPdf(value.edited)) { reply(400, { message: '暂存内容无效。' }); return }
      fs.mkdirSync(directory, { recursive: true })
      temporary = path.join(directory, `draft-${require('node:crypto').randomUUID()}.tmp`)
      fs.writeFileSync(temporary, JSON.stringify({ name: value.name, original: value.original, edited: value.edited, updatedAt: value.updatedAt, page: value.page }))
      fs.renameSync(temporary, target)
      reply(200, { saved: true })
    } catch {
      if (temporary) { try { fs.unlinkSync(temporary) } catch {} }
      reply(500, { message: '本机暂存失败，请及时导出 PDF。' })
    }
  })
}

async function isBackendHealthy(origin) {
  try {
    const response = await fetch(`${origin}/api/health`, { signal: AbortSignal.timeout(1500) })
    if (!response.ok) return false
    const data = await response.json()
    return data.service === 'GetJobs' && data.status === 'UP'
  } catch { return false }
}

function initializeDataDirectory(directory, template) {
  fs.mkdirSync(path.join(directory, 'db'), { recursive: true })
  const database = path.join(directory, 'db', 'getjobs.db')
  if (!fs.existsSync(database)) fs.copyFileSync(template, database, fs.constants.COPYFILE_EXCL)
}

function backendRuntime(resources, platform = process.platform) {
  const windows = platform === 'win32'
  return {
    java: path.join(resources, 'backend', 'runtime', 'bin', windows ? 'java.exe' : 'java'),
    node: path.join(resources, 'backend', windows ? 'node.exe' : 'node'),
    browser: platform === 'darwin' ? path.join(resources, 'backend', 'browser', 'Google Chrome for Testing.app', 'Contents', 'MacOS', 'Google Chrome for Testing') : null,
    temporaryDirectory: windows ? path.win32.join(process.env.SystemRoot || 'C:\\Windows', 'Temp') : os.tmpdir(),
  }
}

module.exports = { createUiServer, isBackendHealthy, initializeDataDirectory, backendRuntime }
