import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { auth } from '@modelcontextprotocol/sdk/client/auth.js'
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js'
import { ElicitRequestSchema } from '@modelcontextprotocol/sdk/types.js'
import { generateChallenge } from 'pkce-challenge'
import { createHttpApp } from './http.js'

const verifier = 'a'.repeat(64)
const callback = 'http://127.0.0.1:55432/callback'
const listen = async (server) => {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
  return 'http://127.0.0.1:' + server.address().port
}

test('HTTP discovery, consent, PKCE, isolated MCP clients, refresh and revocation', async (t) => {
  const calls = []
  const api = createServer(async (req, res) => {
    let body = ''
    for await (const chunk of req) body += chunk
    const send = (data) => res.end(JSON.stringify({ code: 200, data }))
    if (req.url === '/admin/login') {
      const { username } = JSON.parse(body)
      const exp = Math.floor(Date.now() / 1000) + 3600
      return send({
        user: { role: username === 'visitor' ? 'ROLE_visitor' : 'ROLE_admin' },
        token:
          username + '.' + Buffer.from(JSON.stringify({ exp })).toString('base64url') + '.test'
      })
    }
    calls.push([req.url, req.headers.authorization.split('.')[0]])
    if (req.url === '/admin/categoryAndTag') return send({ categories: [], tags: [] })
    if (req.url === '/admin/draft') return send(18)
    if (req.url === '/admin/draft/snapshot?id=18')
      return send({
        version: 'v1',
        draft: {
          id: 18,
          category: { id: 1, name: 'Java' },
          tags: [],
          status: 'DRAFT',
          title: '测试',
          content: 'Markdown'
        }
      })
    if (req.url.startsWith('/admin/draft/publish?')) return send(18)
    if (req.url.startsWith('/admin/blogs')) return send({ blogs: { list: [], total: 0 } })
    return res.writeHead(404).end()
  })
  const base = new URL('/admin/', await listen(api))
  const http = createServer()
  const origin = await listen(http)
  const resource = origin + '/mcp'
  const app = createHttpApp({ base, origin })
  http.on('request', app)
  t.after(() => {
    app.locals.shutdown()
    http.close()
    http.closeAllConnections()
    api.close()
  })
  const request = (path, options) => fetch(origin + path, { redirect: 'manual', ...options })
  const post = (path, body, headers = {}) =>
    request(path, { method: 'POST', body: new URLSearchParams(body), headers })
  const register = (name, uri = callback) =>
    request('/register', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        client_name: name,
        redirect_uris: [uri],
        token_endpoint_auth_method: 'none'
      })
    })

  const unauth = await request('/mcp')
  assert.equal(unauth.status, 401)
  assert.match(unauth.headers.get('www-authenticate'), /oauth-protected-resource\/mcp/)
  assert.equal(
    (await (await request('/.well-known/oauth-protected-resource/mcp')).json()).resource,
    resource
  )
  const metadata = await (await request('/.well-known/oauth-authorization-server')).json()
  assert.deepEqual(metadata.code_challenge_methods_supported, ['S256'])
  assert.equal(
    (await request('/mcp', { headers: { origin: 'https://other.example' } })).status,
    403
  )
  assert.equal((await register('bad', 'https://other.example/cb')).status, 400)
  const a = await (await register('A')).json()
  const b = await (await register('B')).json()
  assert.ok(a.client_id && b.client_id && a.client_id !== b.client_id)
  const authorize = async (client, scope, username, decision = 'allow') => {
    const query = new URLSearchParams({
      client_id: client.client_id,
      redirect_uri: callback,
      response_type: 'code',
      code_challenge: await generateChallenge(verifier),
      code_challenge_method: 'S256',
      resource,
      scope,
      state: 'abc'
    })
    const page = await request('/authorize?' + query)
    assert.equal(page.headers.get('referrer-policy'), 'strict-origin')
    assert.equal(page.status, 200)
    const nonce = (await page.text()).match(/name="nonce" value="([^"]+)"/)[1]
    const cookie = page.headers.get('set-cookie').split(';')[0]
    const form = new URLSearchParams({ username, password: 'fixture', nonce, decision })
    for (const s of scope.split(' ')) form.append('scope', s)
    if (username === 'alice' && decision === 'allow') {
      assert.equal((await post('/consent', form, { origin })).status, 403)
      for (const source of ['null', 'https://other.example']) {
        assert.equal((await post('/consent', form, { origin: source, cookie })).status, 403)
      }
    }
    const response = await post('/consent', form, { origin, cookie })
    if (username === 'visitor') return assert.equal(response.status, 403)
    assert.equal(response.status, 303)
    const result = new URL(response.headers.get('location')).searchParams
    assert.equal(result.get('state'), 'abc')
    if (decision === 'deny') return assert.equal(result.get('error'), 'access_denied')
    return {
      code: result.get('code'),
      grant_type: 'authorization_code',
      client_id: client.client_id,
      code_verifier: verifier,
      redirect_uri: callback,
      resource
    }
  }

  await authorize(a, 'blog:read', 'visitor')
  await authorize(a, 'blog:read', 'alice', 'deny')
  const codeA = await authorize(a, 'blog:read', 'alice')
  const codeB = await authorize(b, 'draft:read draft:write blog:publish', 'bob')
  const exchange = (body) => post('/token', body)
  for (const invalid of [
    { client_id: b.client_id },
    { code_verifier: 'b'.repeat(64) },
    { resource: origin + '/other' },
    { redirect_uri: origin }
  ]) {
    assert.equal((await exchange({ ...codeA, ...invalid })).status, 400)
  }
  const tokensA = await (await exchange(codeA)).json()
  const tokensB = await (await exchange(codeB)).json()
  assert.ok(tokensA.access_token && tokensB.access_token)
  assert.equal((await exchange(codeA)).status, 400)

  let approved = false
  async function connect(token) {
    const client = new Client(
      { name: 'test', version: '1' },
      { capabilities: { elicitation: { form: {} } } }
    )
    client.setRequestHandler(ElicitRequestSchema, () =>
      approved ? { action: 'accept', content: { publish: true } } : { action: 'decline' }
    )
    const transport = new StreamableHTTPClientTransport(new URL(resource), {
      requestInit: { headers: { Authorization: 'Bearer ' + token } }
    })
    await client.connect(transport)
    t.after(() => client.close())
    return { client, transport }
  }
  const reader = await connect(tokensA.access_token)
  const writer = await connect(tokensB.access_token)
  const names = async (c) => (await c.client.listTools()).tools.map((t) => t.name)
  assert.deepEqual(await names(reader), ['list_posts', 'get_article', 'list_taxonomy'])
  assert.ok((await names(writer)).includes('publish_draft'))
  assert.equal(
    (
      await request('/mcp', {
        headers: {
          authorization: 'Bearer ' + tokensB.access_token,
          'mcp-session-id': reader.transport.sessionId
        }
      })
    ).status,
    404
  )
  const call = (c, name, args) => c.client.callTool({ name, arguments: args })
  assert.ok((await call(reader, 'create_draft', { title: 'a', content: 'b' })).isError)
  assert.ok((await call(reader, 'list_posts', { kind: 'drafts' })).isError)
  assert.equal(calls.length, 0)
  await Promise.all([
    call(reader, 'list_posts', { kind: 'blogs' }),
    call(writer, 'create_draft', { title: 'a', content: 'b' })
  ])
  assert.ok(calls.some(([path, user]) => path.startsWith('/admin/blogs') && user === 'alice'))
  assert.ok(calls.some(([path, user]) => path === '/admin/draft' && user === 'bob'))
  const publish = () => call(writer, 'publish_draft', { id: 18, version: 'v1' })
  assert.deepEqual(JSON.parse((await publish()).content[0].text), { published: false })
  approved = true
  assert.equal(JSON.parse((await publish()).content[0].text).published, true)
  assert.equal(calls.filter(([path]) => path.includes('/publish')).length, 1)

  const renew = {
    client_id: a.client_id,
    resource,
    refresh_token: tokensA.refresh_token,
    grant_type: 'refresh_token'
  }
  assert.equal((await exchange({ ...renew, scope: 'draft:write' })).status, 400)
  const next = await (await exchange(renew)).json()
  assert.ok(next.access_token && next.refresh_token !== tokensA.refresh_token)
  assert.equal((await exchange(renew)).status, 400)
  const status = async (token) =>
    (await request('/mcp', { headers: { Authorization: 'Bearer ' + token } })).status
  assert.equal(await status(next.access_token), 401)
  assert.equal(
    (await post('/revoke', { client_id: b.client_id, token: tokensB.refresh_token })).status,
    200
  )
  assert.equal(await status(tokensB.access_token), 401)

  // 再走一遍官方 SDK 自动发现和动态注册，避免只验证手工拼出的请求。
  const saved = {}
  const oauth = {
    redirectUrl: callback,
    clientMetadata: {
      client_name: 'Desktop',
      redirect_uris: [callback],
      token_endpoint_auth_method: 'none'
    },
    saveClientInformation: (value) => {
      saved.client = value
    },
    clientInformation: () => saved.client,
    saveTokens: (value) => {
      saved.tokens = value
    },
    tokens: () => saved.tokens,
    saveCodeVerifier: (value) => {
      saved.verifier = value
    },
    codeVerifier: () => saved.verifier,
    redirectToAuthorization: (url) => {
      saved.url = url
    }
  }
  const options = {
    serverUrl: new URL(resource),
    resourceMetadataUrl: new URL('/.well-known/oauth-protected-resource/mcp', origin)
  }
  assert.equal(await auth(oauth, options), 'REDIRECT')
  const page = await fetch(saved.url)
  const nonce = (await page.text()).match(/name="nonce" value="([^"]+)"/)[1]
  const response = await post(
    '/consent',
    { username: 'alice', password: 'fixture', decision: 'allow', scope: 'blog:read', nonce },
    { origin, cookie: page.headers.get('set-cookie').split(';')[0] }
  )
  const authorizationCode = new URL(response.headers.get('location')).searchParams.get('code')
  assert.equal(await auth(oauth, { ...options, authorizationCode }), 'AUTHORIZED')
  assert.equal(saved.tokens.scope, 'blog:read')
  assert.ok((await names(await connect(saved.tokens.access_token))).includes('get_article'))
})
