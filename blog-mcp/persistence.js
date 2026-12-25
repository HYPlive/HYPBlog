import { createHash, createHmac } from 'node:crypto'
import {
  InvalidClientMetadataError,
  InvalidGrantError,
  InvalidTokenError,
  ServerError
} from '@modelcontextprotocol/sdk/server/auth/errors.js'

const digest = (value) => createHash('sha256').update(value).digest('hex')

/** 将 SDK 的客户端和令牌操作转交给同机 Java 服务，重启后仍从数据库读取授权。 */
export function persistentStore(base, key, onRevoke) {
  if (!['127.0.0.1', 'localhost', '[::1]'].includes(base.hostname) || key.length < 32)
    throw new Error('持久化模式需要本机 Java 后台和独立的 MCP_INTERNAL_KEY')

  // 401 交给各 OAuth 操作处理。服务密钥错误或后台故障直接报错，不回退到内存授权。
  async function call(action, data) {
    const response = await fetch(new URL('/internal/mcp/' + action, base), {
      method: 'POST',
      redirect: 'error',
      signal: AbortSignal.timeout(10000),
      headers: { 'Content-Type': 'application/json', 'X-MCP-Key': key },
      body: JSON.stringify(data)
    })
    if (response.status === 401) return null
    if (!response.ok) throw new ServerError('MCP authorization store unavailable')
    return response.json()
  }

  // SDK 在认证 client_secret_post 时需要原值。按随机客户端 ID 派生，数据库仅存摘要。
  const clientSecret = (id) =>
    createHmac('sha256', key).update('hypblog/client-secret/v1/' + id).digest('hex')

  // 首次兑换和刷新共用响应格式。grantId 仅用于服务端管理会话，不返回给客户端。
  async function exchange(action, input) {
    const result = await call(action, input)
    // Java 已提交重放导致的撤销事务，此时先关闭相关会话，再向客户端返回 invalid_grant。
    if (result?.revoked) onRevoke(result.revoked)
    if (!result || result.revoked) throw new InvalidGrantError('Expired or invalid grant')
    const { grantId, ...tokens } = result
    // 正常轮换也要关闭旧会话，让客户端用新令牌和当前权限重新初始化。
    if (action === 'refresh') onRevoke(grantId)
    return tokens
  }

  return {
    // 仅服务端启动时调用。同步失败必须显式报错，不能用过期清单继续启动。
    async syncCatalog(tools) {
      const result = await call('tools/sync', { tools })
      if (result?.count !== tools.length) throw new Error('MCP 工具同步未完成')
    },
    async register(client) {
      const confidential = client.token_endpoint_auth_method === 'client_secret_post'
      if (confidential) client.client_secret = clientSecret(client.client_id)
      const result = await call('register', {
        clientId: client.client_id,
        name: client.client_name || 'MCP client',
        method: client.token_endpoint_auth_method,
        redirects: client.redirect_uris,
        secretHash: confidential ? digest(client.client_secret) : null
      })
      if (!result) throw new InvalidClientMetadataError('Unable to register client')
      return client
    },
    // 重启后用原服务密钥和客户端 ID 恢复密钥。摘要不匹配时拒绝复用旧注册。
    async client(clientId) {
      const info = await call('client', { clientId })
      if (!info) return undefined
      const { secretHash, ...client } = info
      if (client.token_endpoint_auth_method === 'client_secret_post') {
        client.client_secret = clientSecret(client.client_id)
        if (digest(client.client_secret) !== secretHash) return undefined
      }
      return client
    },
    // 仅首次授权码兑换携带博客 JWT，刷新请求只提交客户端标识、刷新令牌和可选权限。
    grant: ({ clientId, scopes, account }) =>
      exchange('grant', { clientId, scopes, jwt: account.jwt }),
    refresh: (clientId, token, scopes) => exchange('refresh', { clientId, token, scopes }),
    // SDK 用返回的资源、权限和到期时间检查请求，grantId 用来校验会话归属。
    async verify(token) {
      const info = await call('verify', { token })
      if (!info) throw new InvalidTokenError('Sign in or refresh the access token')
      const { clientId, scopes, expiresAt, grantId, enabledTools, publishPolicy } = info
      if (!Array.isArray(enabledTools)) throw new ServerError('Missing MCP tool settings')
      return { token, clientId, scopes, expiresAt, extra: { grantId, enabledTools, publishPolicy } }
    },
    async revoke(clientId, token) {
      const info = await call('revoke', { clientId, token })
      if (info) onRevoke(info.grantId)
    }
  }
}
