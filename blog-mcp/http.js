import { attachAudit } from './audit.js'
import express from 'express'
import { rateLimit } from 'express-rate-limit'
import { randomUUID } from 'node:crypto'
import { StreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/streamableHttp.js'
import { mcpAuthRouter } from '@modelcontextprotocol/sdk/server/auth/router.js'
import { requireBearerAuth } from '@modelcontextprotocol/sdk/server/auth/middleware/bearerAuth.js'
import { isInitializeRequest } from '@modelcontextprotocol/sdk/types.js'
import { createBlogServer } from './blog.js'
import { createProvider } from './oauth.js'
import { permissions } from './consent.js'

export function createHttpApp({
  origin,
  base,
  internalKey,
  redirects = [],
  browserOrigins = [],
  behindProxy = false
}) {
  const issuerUrl = new URL(origin)
  if (
    issuerUrl.href !== issuerUrl.origin + '/' ||
    !(
      issuerUrl.protocol === 'https:' ||
      (issuerUrl.protocol === 'http:' &&
        ['127.0.0.1', 'localhost'].includes(issuerUrl.hostname))
    )
  )
    throw new Error('MCP_PUBLIC_ORIGIN 必须是 HTTPS 站点根地址，本机可用 HTTP')
  const resource = new URL('/mcp', issuerUrl)
  const sessions = new Map()
  const app = express()
  app.disable('x-powered-by')
  if (behindProxy) app.set('trust proxy', 'loopback')
  app.use((req, res, next) => {
    res.set({
      'Cache-Control': 'no-store',
      'X-Frame-Options': 'DENY',
      'Referrer-Policy': 'no-referrer',
      'X-Content-Type-Options': 'nosniff'
    })
    if (req.headers.host?.toLowerCase() !== issuerUrl.host) return res.sendStatus(403)
    next()
  })

  function close(id) {
    const entry = sessions.get(id)
    sessions.delete(id)
    entry?.server.close().catch(() => {})
  }
  const provider = createProvider({
    base,
    internalKey,
    resource,
    redirects,
    // 撤销或刷新只影响当前授权下的会话。同一客户端可能还有其他独立授权。
    onRevoke: (grantId) => {
      for (const [id, entry] of sessions) if (entry.grantId === grantId) close(id)
    }
  })
  const timer = setInterval(() => {
    provider.cleanup()
    for (const [id, entry] of sessions)
      if (entry.expiresAt <= Date.now() / 1000 || entry.lastSeen < Date.now() - 30 * 60000)
        close(id)
  }, 30000)
  timer.unref()
  app.locals.shutdown = () => {
    clearInterval(timer)
    for (const id of sessions.keys()) close(id)
  }

  app.get('/healthz', (_req, res) => res.json({ ok: true }))
  app.post(
    '/token',
    express.urlencoded({ extended: false, inflate: false, limit: '8kb' }),
    (req, res, next) => {
      if (
        req.body?.grant_type === 'authorization_code' &&
        (typeof req.body.code_verifier !== 'string' ||
          !/^[A-Za-z0-9._~-]{43,128}$/.test(req.body.code_verifier))
      ) {
        return res.status(400).json({ error: 'invalid_request' })
      }
      next()
    }
  )
  app.post(
    '/consent',
    rateLimit({ windowMs: 60000, limit: 10 }),
    express.urlencoded({ extended: false, limit: '8kb' }),
    (req, res) => {
      if (req.headers.origin !== issuerUrl.origin) return res.sendStatus(403)
      return provider.consent(req, res)
    }
  )
  app.use(
    mcpAuthRouter({
      provider,
      issuerUrl,
      resourceServerUrl: resource,
      scopesSupported: Object.keys(permissions),
      resourceName: 'HYPBlog'
    })
  )

  // 浏览器客户端显式允许来源；原生应用通常不发送 Origin。
  app.all(
    '/mcp',
    (req, res, next) => {
      const source = req.headers.origin
      if (source && source !== issuerUrl.origin && !browserOrigins.includes(source))
        return res.sendStatus(403)
      if (source) {
        res.vary('Origin')
        res.set({
          'Access-Control-Allow-Origin': source,
          'Access-Control-Allow-Methods': 'GET, POST, DELETE, OPTIONS',
          'Access-Control-Allow-Headers':
            'Authorization, Content-Type, MCP-Protocol-Version, Mcp-Session-Id, Last-Event-ID',
          'Access-Control-Expose-Headers': 'Mcp-Session-Id, WWW-Authenticate'
        })
      }
      if (req.method === 'OPTIONS') return res.sendStatus(204)
      if (!['POST', 'GET', 'DELETE'].includes(req.method)) return res.sendStatus(405)
      next()
    },
    rateLimit({ windowMs: 60000, limit: 300 }),
    requireBearerAuth({
      verifier: provider,
      expectedResource: resource,
      resourceMetadataUrl: new URL('/.well-known/oauth-protected-resource/mcp', issuerUrl).href
    }),
    express.json({ limit: '2mb' }),
    async (req, res) => {
      const { token, extra, scopes, expiresAt } = req.auth
      const sessionId = req.get('mcp-session-id')
      if (sessionId) {
        const entry = sessions.get(sessionId)
        // 会话 ID 不能替代 Bearer 令牌，也不能被另一份有效授权复用。
        if (!entry || entry.grantId !== extra.grantId) return res.sendStatus(404)
        // 工具列表在初始化时按权限生成。后台调整权限后让客户端重新发现工具。
        if (entry.scopes !== JSON.stringify(scopes)) {
          close(sessionId)
          return res.sendStatus(404)
        }
        // 每次请求按最新开关更新工具列表，已建立的会话也受限制。
        entry.syncTools(extra.enabledTools, extra.publishPolicy)
        entry.lastSeen = Date.now()
        return entry.transport.handleRequest(req, res, req.body)
      }
      if (req.method !== 'POST' || !isInitializeRequest(req.body))
        return res.status(400).send('Initialize first')
      if (sessions.size >= 200) return res.sendStatus(503)

      const { server, syncTools, toolState } = createBlogServer({
        base,
        scopes,
        publicOrigin: issuerUrl.origin,
        internalKey,
        // 持久化模式转发 MCP 访问令牌，由 Java 再次检查权限；兼容模式从内存取博客 JWT。
        getToken: () => internalKey ? token : provider.backendToken(token)
      })
      syncTools(extra.enabledTools, extra.publishPolicy)
      const transport = new StreamableHTTPServerTransport({
        sessionIdGenerator: randomUUID,
        onsessioninitialized: (id) =>
          sessions.set(id, {
            syncTools,
            server,
            transport,
            expiresAt,
            grantId: extra.grantId,
            scopes: JSON.stringify(scopes),
            lastSeen: Date.now()
          })
      })
      transport.onclose = () => sessions.delete(transport.sessionId)
      await server.connect(transport)
      if (internalKey) attachAudit(transport, { base, internalKey, grantId: extra.grantId, toolState })
      await transport.handleRequest(req, res, req.body)
      if (!transport.sessionId) await server.close()
    }
  )
  // 避免向客户端转发含请求正文、令牌或内部路径的异常。
  app.use((err, _req, res, next) => {
    if (res.headersSent) return next(err)
    res.sendStatus([400, 413, 415].includes(err.status) ? err.status : 500)
  })
  return app
}
