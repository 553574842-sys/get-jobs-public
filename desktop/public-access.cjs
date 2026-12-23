const { createHash, createHmac, randomBytes, timingSafeEqual } = require('node:crypto')

const cookieName = '__Secure-GetJobsAccess'
const sessionSeconds = 24 * 60 * 60
const sessionPattern = /^(\d{10})\.([A-Za-z0-9_-]{22})\.([A-Za-z0-9_-]{43})$/
const securityHeaders = {
  'Cache-Control': 'private, no-store',
  'Referrer-Policy': 'same-origin',
  'X-Content-Type-Options': 'nosniff',
  'Content-Security-Policy': "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
}

function escapeAttribute(text) {
  return text.replace(/[&"<>]/g, character => ({ '&': '&amp;', '"': '&quot;', '<': '&lt;', '>': '&gt;' })[character])
}

function createPublicAccess({ origin, basePath, accessKeyHash, sessionSecret, enforce = false }) {
  if (typeof origin !== 'string' || !origin.startsWith('https://') || new URL(origin).origin !== origin
    || !(enforce && basePath === '') && !/^\/[a-z0-9-]+(?:\/[a-z0-9-]+)*$/.test(basePath)
    || !/^[a-f0-9]{64}$/.test(accessKeyHash) || !/^[a-f0-9]{64}$/.test(sessionSecret)) {
    throw new Error('网站访问 Key 配置无效')
  }
  const verifier = Buffer.from(accessKeyHash, 'hex')
  const signingKey = Buffer.from(sessionSecret, 'hex')
  const loginPath = `${basePath}/access`
  const now = () => Math.floor(Date.now() / 1000)
  const signature = session => createHmac('sha256', signingKey).update(session).digest()

  function returnPath(value) {
    if (typeof value === 'string' && value.length <= 2048 && value.startsWith(basePath + '/')) {
      const target = new URL(value, origin)
      if (target.origin === origin && target.pathname.startsWith(basePath + '/') && target.pathname !== loginPath) {
        return target.pathname + target.search
      }
    }
    return basePath + '/'
  }

  function authorized(request) {
    const cookie = String(request.headers.cookie ?? '').split(';').map(part => part.trim())
      .find(part => part.startsWith(cookieName + '='))
    const match = sessionPattern.exec(cookie?.slice(cookieName.length + 1) ?? '')
    return Boolean(match && Number(match[1]) > now()
      && timingSafeEqual(signature(`${match[1]}.${match[2]}`), Buffer.from(match[3], 'base64url')))
  }

  function page(response, status, target, error = '') {
    response.writeHead(status, { ...securityHeaders, 'Content-Type': 'text/html; charset=utf-8' })
    response.end(`<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>访问 Get Jobs</title>
<style>
:root{color-scheme:light dark;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei UI",sans-serif;color:#1d1d1f;background:#f5f5f7}
body{margin:0;min-height:100vh;display:grid;align-items:center;justify-items:center}main{width:min(100% - 32px,380px);box-sizing:border-box;border:1px solid #d2d2d7;border-radius:12px;background:#fff;padding:32px}
h1{font-size:26px;line-height:1.25;margin:0 0 24px}form{display:grid;gap:10px}label{font-size:14px;font-weight:600}input,button{box-sizing:border-box;width:100%;padding:11px 12px;border-radius:8px;border:1px solid #d2d2d7;font:inherit}input{background:inherit;color:inherit}button{margin-top:8px;cursor:pointer;background:#1d1d1f;color:#fff;border-color:#1d1d1f;font-weight:600}p{color:#a12222;font-size:13px;margin:0}
@media(prefers-color-scheme:dark){:root{color:#f5f5f7;background:#151516}main{background:#222224;border-color:#3f3f43}input{border-color:#55555a}button{color:#141415;background:#f5f5f7;border-color:#f5f5f7}p{color:#ff9a94}}
</style><main><h1>访问 Get Jobs</h1><form method="post" action="${loginPath}"><label for="access-key">访问 Key</label>
<input id="access-key" name="key" type="password" autocomplete="current-password" autocapitalize="none" spellcheck="false" required maxlength="128"${error ? ' aria-invalid="true" aria-describedby="error"' : ''}>
<input type="hidden" name="returnTo" value="${escapeAttribute(target)}">${error ? `<p id="error" role="alert">${error}</p>` : ''}<button type="submit">进入工作台</button></form></main></html>`)
  }

  async function login(request, response) {
    const suggested = returnPath(request.headers['x-getjobs-return-to'])
    if (request.method === 'GET' || request.method === 'HEAD') {
      if (authorized(request)) { response.writeHead(303, { ...securityHeaders, Location: suggested }).end(); return }
      page(response, 200, suggested)
      return
    }
    if (request.method !== 'POST') { response.writeHead(405, { ...securityHeaders, Allow: 'GET, HEAD, POST' }).end(); return }
    if (request.headers.origin !== origin || !/^application\/x-www-form-urlencoded(?:\s*;.*)?$/i.test(request.headers['content-type'] ?? '')) {
      page(response, 403, suggested, '请从网站访问页提交 Key。')
      return
    }
    const chunks = []
    let size = 0
    for await (const chunk of request) {
      size += chunk.length
      if (size <= 2048) chunks.push(chunk)
    }
    if (size > 2048) { page(response, 413, suggested, '访问 Key 过长。'); return }
    const form = new URLSearchParams(Buffer.concat(chunks).toString('utf8'))
    const target = returnPath(form.get('returnTo'))
    const entered = form.get('key')?.trim() ?? ''
    if (entered.length > 128 || !timingSafeEqual(verifier, createHash('sha256').update(entered).digest())) {
      page(response, 401, target, '访问 Key 不正确。')
      return
    }
    const session = `${now() + sessionSeconds}.${randomBytes(16).toString('base64url')}`
    response.writeHead(303, {
      ...securityHeaders,
      Location: target,
      'Set-Cookie': `${cookieName}=${session}.${signature(session).toString('base64url')}; Path=${basePath || '/'}; Max-Age=${sessionSeconds}; Secure; HttpOnly; SameSite=Lax`,
    }).end()
  }

  return (request, response, pathname) => {
    if (pathname === '/public-access/check') {
      response.writeHead(authorized(request) ? 204 : 401, securityHeaders).end()
      return true
    }
    if (pathname !== '/public-access/login' && !(enforce && pathname === loginPath)) {
      if (!enforce || authorized(request)) return false
      if (request.method === 'GET' && request.headers.accept?.includes('text/html')) {
        response.writeHead(303, { ...securityHeaders, Location: loginPath }).end()
      } else response.writeHead(401, securityHeaders).end()
      return true
    }
    void login(request, response).catch(() => {
      if (!response.headersSent) response.writeHead(500, securityHeaders)
      response.end()
    })
    return true
  }
}

module.exports = { createPublicAccess }
