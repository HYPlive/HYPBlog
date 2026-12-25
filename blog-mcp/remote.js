import { createBlogServer, getAdminUrl } from './blog.js'
import { persistentStore } from './persistence.js'
import { createHttpApp } from './http.js'
import { existsSync, readFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'

const port = Number(process.env.MCP_PORT || 3100)
const origin = process.env.MCP_PUBLIC_ORIGIN || 'http://127.0.0.1:' + port
const devFile = join(homedir(), '.hypblog', 'mcp-dev.key')
// 两个进程必须使用同一服务密钥。仅默认本地地址自动读取开发密钥，线上通过环境变量配置。
const internalKey = process.env.MCP_INTERNAL_KEY ||
  (origin === 'http://127.0.0.1:3100' && existsSync(devFile)
    ? readFileSync(devFile, 'utf8').trim()
    : undefined)
const list = (value) =>
  value
    ?.split(',')
    .map((v) => v.trim())
    .filter(Boolean) ?? []
const base = getAdminUrl()
const app = createHttpApp({
  origin,
  internalKey,
  base,
  redirects: list(process.env.MCP_REDIRECT_URIS),
  browserOrigins: list(process.env.MCP_BROWSER_ORIGINS),
  behindProxy: process.env.MCP_TRUST_PROXY === '1'
})
// 使用不绑定用户的完整注册表。提示模板和本机临时登录工具不属于远程工具清单。
if (internalKey) {
  const { catalog, server } = createBlogServer({ base })
  try {
    await persistentStore(base, internalKey).syncCatalog(catalog)
  } catch (error) {
    throw new Error('MCP 工具同步失败，请检查 Java 服务、数据库迁移和内部密钥', { cause: error })
  } finally {
    await server.close()
  }
}
const listener = app.listen(port, '127.0.0.1', (error) => {
  if (error) throw error
  console.log('HYPBlog MCP ' + new URL('/mcp', origin).href)
  console.log(internalKey ? 'OAuth: MySQL via blog-api' : 'OAuth: temporary in-memory store')
})
for (const signal of ['SIGINT', 'SIGTERM'])
  process.once(signal, () => {
    app.locals.shutdown()
    listener.close()
  })
