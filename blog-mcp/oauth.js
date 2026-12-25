import { randomBytes, randomUUID } from 'node:crypto'
import {
  InvalidClientMetadataError,
  InvalidGrantError,
  InvalidRequestError,
  InvalidScopeError,
  InvalidTargetError,
  InvalidTokenError
} from '@modelcontextprotocol/sdk/server/auth/errors.js'
import { permissions, showConsent } from './consent.js'
import { persistentStore } from './persistence.js'

const now = () => Math.floor(Date.now() / 1000)
const secret = () => randomBytes(32).toString('base64url')
const loopback = ['127.0.0.1', 'localhost', '[::1]']

// 仅接受受信任 blog-api 登录接口直接返回的凭据；外部请求不能提交博客 JWT。
async function login(base, username, password) {
  const response = await fetch(new URL('login', base), {
    method: 'POST',
    redirect: 'error',
    signal: AbortSignal.timeout(10000),
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password })
  })
  const result = await response.json()
  if (!response.ok || result.code !== 200 || result.data?.user?.role !== 'ROLE_admin')
    return null
  const jwt = result.data.token
  // JWT 由后台签发和验证。这里只读取有效期，以限制下游授权的最长寿命。
  const { exp } = JSON.parse(Buffer.from(jwt.split('.')[1], 'base64url').toString())
  if (!Number.isSafeInteger(exp) || exp <= now()) return null
  return { jwt, expiresAt: Math.min(exp, now() + 7 * 86400) }
}

// 授权表单和一次性授权码只在进程内存中存活。配置服务密钥时，长期记录交给 Java。
export function createProvider({ base, resource, redirects, onRevoke, internalKey }) {
  // 启动时选定存储方式。持久化模式只用本地 Map 暂存待确认请求和一次性授权码。
  const store = internalKey ? persistentStore(base, internalKey, onRevoke) : null
  const clients = new Map()
  const pending = new Map()
  const codes = new Map()
  const access = new Map()
  const refresh = new Map()
  const used = new Map()
  const secure = resource.protocol === 'https:'
  const cookieName = secure ? '__Host-hypblog' : 'hypblog-local'
  const cookieOptions = { httpOnly: true, secure, sameSite: 'lax', path: '/' }

  function checkResource(url) {
    if (url?.href !== resource.href)
      throw new InvalidTargetError('Expected resource ' + resource.href)
  }
  function checkClient(record, client) {
    if (!record || record.expiresAt <= now() || record.clientId !== client.client_id)
      throw new InvalidGrantError('Expired or invalid grant')
  }
  function revoke(grant) {
    access.delete(grant.access)
    refresh.delete(grant.refresh)
    for (const [key, item] of used) if (item === grant) used.delete(key)
    onRevoke(grant.id)
  }

  function issue(grant) {
    const lifetime = Math.min(900, grant.expiresAt - now())
    if (lifetime <= 0) throw new InvalidGrantError('Login expired')
    grant.access = secret()
    grant.refresh = secret()
    grant.accessExpires = now() + lifetime
    access.set(grant.access, grant)
    refresh.set(grant.refresh, grant)
    return {
      token_type: 'Bearer',
      access_token: grant.access,
      refresh_token: grant.refresh,
      expires_in: lifetime,
      scope: grant.scopes.join(' ')
    }
  }

  function getGrant(token) {
    const grant = access.get(token)
    if (!grant || grant.accessExpires <= now())
      throw new InvalidTokenError('Sign in or refresh the access token')
    return grant
  }

  function callback(res, request, params) {
    const target = new URL(request.params.redirectUri)
    target.searchParams.set('iss', new URL('/', resource).href)
    if (request.params.state !== undefined)
      target.searchParams.set('state', request.params.state)
    for (const [key, value] of Object.entries(params)) target.searchParams.set(key, value)
    res.redirect(303, target.href)
  }

  return {
    clientsStore: {
      getClient: (id) => store ? store.client(id) : clients.get(id),
      registerClient(client) {
        if (
          !client.redirect_uris.length ||
          client.redirect_uris.length > 10 ||
          !['none', 'client_secret_post'].includes(
            client.token_endpoint_auth_method ?? 'client_secret_post'
          )
        )
          throw new InvalidClientMetadataError(
            'Use none or client_secret_post and an approved callback'
          )
        for (const raw of client.redirect_uris) {
          const url = new URL(raw)
          const local =
            loopback.includes(url.hostname) && ['http:', 'https:'].includes(url.protocol)
          if (
            url.username ||
            url.password ||
            raw.includes('#') ||
            (!local && !(url.protocol === 'https:' && redirects.includes(raw)))
          )
            throw new InvalidClientMetadataError('Callback is not approved')
        }
        if (clients.size >= 1000)
          throw new InvalidClientMetadataError('Registration capacity reached')
        const registered = {
          ...client,
          client_id: randomUUID(),
          client_id_issued_at: now(),
          token_endpoint_auth_method: client.token_endpoint_auth_method ?? 'client_secret_post'
        }
        if (store) return store.register(registered)
        clients.set(registered.client_id, registered)
        return registered
      }
    },

    authorize(client, params, res) {
      checkResource(params.resource)
      if (
        !/^[A-Za-z0-9_-]{43}$/.test(params.codeChallenge) ||
        params.redirectUri.includes('#') ||
        new URL(params.redirectUri).username ||
        new URL(params.redirectUri).password
      )
        throw new InvalidRequestError('Invalid challenge or redirect URI')
      const scopes = params.scopes.length ? [...new Set(params.scopes)] : ['blog:read']
      if (scopes.some((s) => !Object.hasOwn(permissions, s)))
        throw new InvalidScopeError('Unknown scope')
      const nonce = secret()
      const binding = secret()
      const request = { client, params, scopes, binding, expiresAt: now() + 300 }
      pending.set(nonce, request)
      res.cookie(cookieName + '-' + nonce, binding, { ...cookieOptions, maxAge: 300000 })
      showConsent(res, request, nonce)
    },

    async consent(req, res) {
      const { nonce, decision, username, password, scope } = req.body || {}
      const request = pending.get(nonce)
      const cookies = (req.headers.cookie || '').split(/;\s*/)
      if (
        !request ||
        request.expiresAt <= now() ||
        !cookies.includes(cookieName + '-' + nonce + '=' + request.binding)
      )
        return res.status(403).send('授权请求无效，请从客户端重新连接。')
      pending.delete(nonce)
      res.clearCookie(cookieName + '-' + nonce, cookieOptions)
      if (decision !== 'allow') return callback(res, request, { error: 'access_denied' })
      const selected = [].concat(scope || [])
      if (
        !selected.length ||
        selected.some((s) => !request.scopes.includes(s)) ||
        (selected.includes('blog:publish') && !selected.includes('draft:read'))
      )
        return res
          .status(400)
          .send('请选择已申请的权限，发布需要读取草稿。请从客户端重新连接。')
      if (
        typeof username !== 'string' ||
        typeof password !== 'string' ||
        !username ||
        !password
      )
        return res.status(400).send('需要管理员账号和密码')
      const account = await login(base, username, password).catch(() => null)
      if (!account)
        return res.status(403).send('管理员登录失败，请检查账号和后台连接，然后重新发起授权。')
      const code = secret()
      codes.set(code, {
        clientId: request.client.client_id,
        challenge: request.params.codeChallenge,
        redirectUri: request.params.redirectUri,
        scopes: selected,
        account,
        expiresAt: now() + 60
      })
      callback(res, request, { code })
    },

    // SDK 在调用 exchangeAuthorizationCode 前完成 S256 PKCE 校验。
    challengeForAuthorizationCode(client, code) {
      const record = codes.get(code)
      checkClient(record, client)
      return record.challenge
    },

    exchangeAuthorizationCode(client, code, _verifier, redirectUri, target) {
      checkResource(target)
      const record = codes.get(code)
      checkClient(record, client)
      if (redirectUri !== record.redirectUri) throw new InvalidGrantError('Callback mismatch')
      // 先消费授权码，再等待 Java 完成签发，避免并发请求重复兑换同一个授权码。
      codes.delete(code)
      if (store) return store.grant(record)
      return issue({
        ...record.account,
        id: randomUUID(),
        clientId: record.clientId,
        scopes: record.scopes
      })
    },

    // SDK 收到 refresh_token 请求后调用此方法。持久化模式由 Java 在同一事务中完成轮换和重放检测。
    exchangeRefreshToken(client, token, scopes, target) {
      checkResource(target)
      if (store) return store.refresh(client.client_id, token, scopes)
      const replay = used.get(token)
      if (replay?.clientId === client.client_id) revoke(replay)
      const grant = refresh.get(token)
      checkClient(grant, client)
      if (scopes?.some((s) => !grant.scopes.includes(s)))
        throw new InvalidScopeError('Scope escalation denied')
      if (scopes) grant.scopes = scopes
      access.delete(grant.access)
      refresh.delete(token)
      used.set(token, grant)
      // 关闭旧会话，避免复用刷新前的权限或尚待确认的写操作。
      onRevoke(grant.id)
      return issue(grant)
    },

    // 按当前令牌查询授权，Node 重启后无需恢复上次进程的 HTTP 会话。
    async verifyAccessToken(token) {
      if (store) return { ...(await store.verify(token)), resource }
      const grant = getGrant(token)
      return {
        token,
        clientId: grant.clientId,
        scopes: grant.scopes,
        expiresAt: grant.accessExpires,
        resource,
        extra: { grantId: grant.id }
      }
    },

    backendToken(token) {
      return getGrant(token).jwt
    },

    revokeToken(client, { token }) {
      if (store) return store.revoke(client.client_id, token)
      const grant = access.get(token) || refresh.get(token)
      if (grant?.clientId === client.client_id) revoke(grant)
    },

    cleanup() {
      for (const store of [pending, codes])
        for (const [key, item] of store) if (item.expiresAt <= now()) store.delete(key)
      for (const grant of refresh.values()) if (grant.expiresAt <= now()) revoke(grant)
      for (const [key, client] of clients)
        if (client.client_id_issued_at + 30 * 86400 <= now()) clients.delete(key)
    }
  }
}
