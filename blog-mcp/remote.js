import { getAdminUrl } from './blog.js'
import { createHttpApp } from './http.js'

const port = Number(process.env.MCP_PORT || 3100)
const origin = process.env.MCP_PUBLIC_ORIGIN || 'http://127.0.0.1:' + port
const list = (value) =>
  value
    ?.split(',')
    .map((v) => v.trim())
    .filter(Boolean) ?? []
const app = createHttpApp({
  origin,
  base: getAdminUrl(),
  redirects: list(process.env.MCP_REDIRECT_URIS),
  browserOrigins: list(process.env.MCP_BROWSER_ORIGINS),
  behindProxy: process.env.MCP_TRUST_PROXY === '1'
})
const listener = app.listen(port, '127.0.0.1', (error) => {
  if (error) throw error
  console.log('HYPBlog MCP ' + new URL('/mcp', origin).href)
})
for (const signal of ['SIGINT', 'SIGTERM'])
  process.once(signal, () => {
    app.locals.shutdown()
    listener.close()
  })
