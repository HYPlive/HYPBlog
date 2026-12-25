// 由 McpPersistenceIT 在隔离的 Spring Boot 和 MySQL 环境下运行。
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { randomBytes } from 'node:crypto'
import { generateChallenge } from 'pkce-challenge'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StreamableHTTPClientTransport } from '@modelcontextprotocol/sdk/client/streamableHttp.js'
import { createBlogServer } from './blog.js'

const origin = process.env.MCP_PUBLIC_ORIGIN
const resource = origin + '/mcp'
const admin = process.env.HYPBLOG_ADMIN_URL
assert.match(origin, /^http:\/\/127\.0\.0\.1:\d+$/)
assert.match(admin, /^http:\/\/127\.0\.0\.1:\d+\/admin$/)
assert.equal(process.env.HYPBLOG_MCP_IT, '1')
let child
// 真正停止并重新启动 Node，客户端保留原令牌，确保测试不依赖旧进程中的 Map。
async function restart() {
  if (child) {
    const exited = once(child, 'exit')
    child.kill()
    await exited
  }
  child = spawn(process.execPath, ['remote.js'], { stdio: ['ignore', 'pipe', 'inherit'] })
  await Promise.race([once(child.stdout, 'data'), once(child, 'exit').then(() => {
    throw new Error('MCP startup failed')
  })])
}

const post = (path, data, headers = {}) => fetch(origin + path, {
  method: 'POST', body: new URLSearchParams(data), redirect: 'manual', headers
})
async function login(method, scope = 'blog:read') {
  const redirect_uri = 'http://127.0.0.1:53181/callback'
  const registered = await fetch(origin + '/register', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ client_name: 'fixture', redirect_uris: [redirect_uri], token_endpoint_auth_method: method })
  })
  assert.equal(registered.status, 201, 'registration')
  const { client_id, client_secret } = await registered.json()
  const client = client_secret ? { client_id, client_secret } : { client_id }
  assert.equal(!!client_secret, method === 'client_secret_post')
  const code_verifier = randomBytes(48).toString('base64url')
  const query = new URLSearchParams({ client_id, redirect_uri, resource, scope, response_type: 'code',
    code_challenge_method: 'S256', code_challenge: await generateChallenge(code_verifier) })
  const page = await fetch(origin + '/authorize?' + query, { redirect: 'manual' })
  assert.equal(page.status, 200, 'authorization page')
  const nonce = (await page.text()).match(/name="nonce" value="([^"]+)"/)[1]
  const cookie = page.headers.get('set-cookie').split(';')[0]
  const form = new URLSearchParams({ username: 'fixture', password: 'fixture', nonce, decision: 'allow' })
  for (const name of scope.split(' ')) form.append('scope', name)
  const approved = await post('/consent', form, { origin, cookie })
  assert.equal(approved.status, 303, 'login')
  const code = new URL(approved.headers.get('location')).searchParams.get('code')
  const tokens = await post('/token', { ...client, resource, code_verifier, code, redirect_uri, grant_type: 'authorization_code' })
  assert.equal(tokens.status, 200, 'exchange')
  return { client, ...await tokens.json() }
}

// 使用独立的测试授权验证管理员操作，不改动后续用来检查隔离性的客户端。
async function testManagement(other) {
  const url = admin + '/mcp/authorizations'
  const cms = async username => {
    const res = await fetch(admin + '/login', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, password: 'fixture' })
    })
    const result = await res.json()
    assert.equal(result.code, 200)
    return result.data.token
  }
  const Authorization = await cms('fixture')
  const guest = await cms('guest')
  const overview = async (days, token = Authorization) => fetch(admin + '/mcp/overview?days=' + days,
    { headers: { Authorization: token } })
  assert.equal((await overview(7, guest)).status, 403)
  assert.equal((await (await overview(365)).json()).code, 400)
  const empty = (await (await overview(30)).json()).data
  assert.equal(empty.activeGrants, 2)
  assert.equal(empty.trend.length, 30)
  assert.ok(empty.trend.every(day => day.calls === 0))
  assert.equal(empty.recentIssues.length, 0)
  assert.equal((await fetch(admin + '/mcp/publish-defaults', { headers: { Authorization: guest } })).status, 403)
  const tools = admin + '/mcp/tools'
  assert.equal((await fetch(tools, { headers: { Authorization: guest } })).status, 403)
  const list = await (await fetch(tools, { headers: { Authorization } })).json()
  assert.equal(list.data.length, 7)
  const taxonomy = list.data.find(t => t.toolName === 'list_taxonomy')
  const toggle = async enabled => {
    const res = await fetch(tools + '/' + taxonomy.id + '/status', {
      method: 'PUT', headers: { Authorization, 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled })
    })
    return (await res.json()).code
  }
  const connected = new Client({ name: 'toggle', version: '1' })
  await connected.connect(new StreamableHTTPClientTransport(new URL(resource), {
    requestInit: { headers: { Authorization: 'Bearer ' + other.access_token } }
  }))
  const names = async () => (await connected.listTools()).tools.map(t => t.name)
  assert.ok((await names()).includes('list_taxonomy'))
  assert.equal(await toggle('false'), 400)
  assert.equal(await toggle(false), 200)
  // 即使客户端只能读文章，工具清单也必须包含全部管理工具。
  const limited = createBlogServer({ base: new URL(admin), scopes: ['blog:read'] })
  const catalog = limited.catalog
  await limited.server.close()
  assert.equal(catalog.length, 7)
  const sync = async (tools, key = process.env.MCP_INTERNAL_KEY) => fetch(new URL('/internal/mcp/tools/sync', admin), {
    method: 'POST', headers: { 'X-MCP-Key': key, 'Content-Type': 'application/json' },
    body: JSON.stringify({ tools })
  })
  const listTools = async () => (await (await fetch(tools, { headers: { Authorization } })).json()).data
  assert.equal((await sync(catalog, 'wrong')).status, 403)
  assert.equal((await sync([])).status, 400)
  assert.equal((await sync([catalog[0], catalog[0]])).status, 400)
  const extra = { ...catalog[0], toolName: 'example_test', displayName: '示例工具' }
  assert.equal((await sync([...catalog, extra])).status, 200)
  const found = (await listTools()).find(t => t.toolName === extra.toolName)
  assert.ok(found.registered && !found.enabled)
  const enableTest = async () => (await (await fetch(tools + '/' + found.id + '/status', {
    method: 'PUT', headers: { Authorization, 'Content-Type': 'application/json' },
    body: JSON.stringify({ enabled: true })
  })).json()).code
  assert.equal(await enableTest(), 200)
  const extraRow = async () => (await listTools()).find(t => t.id === found.id)
  extra.description = '文案变更'
  assert.equal((await sync([...catalog, extra])).status, 200)
  assert.equal((await extraRow()).description, extra.description)
  assert.equal((await extraRow()).enabled, true)
  assert.equal((await sync([...catalog, { ...extra, riskLevel: 'HIGH' }])).status, 200)
  assert.equal((await extraRow()).enabled, false)
  assert.equal((await sync(catalog)).status, 200)
  assert.equal((await extraRow()).registered, false)
  assert.equal(await enableTest(), 404)
  assert.equal((await sync([...catalog, extra])).status, 200)
  assert.equal((await extraRow()).enabled, false)
  assert.equal((await sync(catalog)).status, 200)
  assert.equal((await listTools()).find(t => t.id === taxonomy.id).enabled, false)
  assert.ok(!(await names()).includes('list_taxonomy'))
  const blocked = await connected.callTool({ name: 'list_taxonomy', arguments: {} }).catch(e => ({isError: e.code === -32602}))
  assert.ok(blocked.isError)
  const shared = tool => fetch(admin + '/categoryAndTag', { headers: {
    'X-MCP-Key': process.env.MCP_INTERNAL_KEY, 'X-MCP-Token': other.access_token, 'X-MCP-Tool': tool
  }})
  assert.equal((await shared('list_taxonomy')).status, 403)
  assert.equal((await shared('create_draft')).status, 200)
  assert.equal(await toggle(true), 200)
  assert.ok((await names()).includes('list_taxonomy'))
  assert.ok(!(await connected.callTool({ name: 'list_taxonomy', arguments: {} })).isError)
  await connected.callTool({ name: 'get_article', arguments: { id: 19, body: 'secret-placeholder' } })
  await connected.callTool({ name: 'get_draft', arguments: { id: 23 } }).catch(() => {})
  const logUrl = admin + '/mcp/logs'
  const logs = async (q = '') => (await (await fetch(logUrl + q, { headers: { Authorization } })).json()).data
  assert.equal((await fetch(logUrl, { headers: { Authorization: guest } })).status, 403)
  const history = await logs('?tool=list_taxonomy')
  assert.equal(history.total, 2)
  assert.deepEqual(history.list.map(row => row.result), ['SUCCESS', 'DENIED'])
  assert.equal(history.list[1].errorCode, 'DISABLED')
  const failed = await logs('?tool=get_article&result=FAILED')
  assert.equal(failed.list[0].targetId, 19)
  assert.ok(!JSON.stringify(failed).includes('secret-placeholder'))
  const filtered = await logs('?client=' + history.list[0].clientId + '&pageSize=1&start=1')
  assert.equal(filtered.list.length, 1)
  assert.equal(filtered.total, 4)
  assert.equal(filtered.list[0].errorCode, 'SCOPE')
  assert.equal((await logs('?end=1')).total, 0)
  // 同一连接并发使用不同的目标和权限，检查请求追踪、参数脱敏和授权隔离。
  await Promise.all([
    connected.callTool({ name: 'get_article', arguments: { id: 27, extra: 'secret-placeholder' } }),
    connected.callTool({ name: 'get_draft', arguments: { id: 33 } }).catch(() => {})
  ])
  const concurrent = (await logs()).list
  assert.equal(concurrent.length, 6)
  const dashboard = (await (await overview(7)).json()).data
  assert.equal(dashboard.trend.length, 7)
  assert.equal(dashboard.trend.at(-1).calls, 6)
  assert.equal(dashboard.trend.at(-1).successes, 1)
  assert.equal(dashboard.tools.enabled, 7)
  assert.equal(dashboard.grantRanking[0].calls, 6)
  assert.equal(dashboard.toolRanking.length, 3)
  assert.equal(dashboard.recentIssues.length, 5)
  assert.ok(!JSON.stringify(dashboard).includes('secret-placeholder'))
  assert.equal(new Set(concurrent.map(row => row.requestId)).size, 6)
  assert.equal(concurrent.find(row => row.targetId === 27).errorCode, 'INVALID_INPUT')
  assert.equal(concurrent.find(row => row.targetId === 33).errorCode, 'SCOPE')
  assert.equal((await fetch(new URL('/internal/mcp/audit', admin), {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}'
  })).status, 403)
  await connected.close()
  const denied = await fetch(url, { headers: { Authorization: guest } })
  assert.equal(denied.status, 403)
  const api = async (path, body, code = 200) => {
    const response = await fetch(url + path, {
      method: !body ? 'GET' : path.endsWith('/revoke') ? 'POST' : 'PUT',
      headers: { Authorization, 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    })
    const result = await response.json()
    assert.equal(result.code, code, path + ' ' + result.msg)
    return result.data
  }
  const d = await login('none', 'blog:read draft:read')
  const page = await api('?keyword=fixture&status=ACTIVE&pageSize=1')
  assert.equal(page.total, 3)
  assert.equal(page.list.length, 1)
  const path = '/' + page.list[0].id
  const row = await api(path)
  assert.equal(row.clientId, d.client.client_id)
  assert.ok(!/secret|token|password/i.test(JSON.stringify(row)))
  const version = row.version
  await api(path + '/publish-policy', { version, publishPolicy: 'DIRECT' }, 400)
  await api(path + '/remark', { version, remark: 'local test' })
  assert.equal((await api('?keyword=local%20test')).total, 1)
  await api(path + '/revoke', { version }, 409)
  const edit = await api(path)
  await api(path + '/scopes', { version: edit.version, scopes: ['draft:write'] }, 400)
  await api(path + '/scopes', { version: edit.version, scopes: [] }, 400)
  const client = new Client({ name: 'old-session', version: '1' })
  const headers = { Authorization: 'Bearer ' + d.access_token }
  const transport = new StreamableHTTPClientTransport(new URL(resource), { requestInit: { headers } })
  await client.connect(transport)
  try {
    await api(path + '/scopes', { version: edit.version, scopes: ['draft:read'] })
    const stale = await fetch(resource, { headers: { ...headers, 'mcp-session-id': transport.sessionId } })
    assert.equal(stale.status, 404)
  } finally {
    await client.close()
  }
  const narrowed = await api(path)
  assert.deepEqual(narrowed.scopes, ['draft:read'])
  assert.deepEqual(narrowed.originalScopes, ['blog:read', 'draft:read'])
  const forbidden = await fetch(admin + '/blogs', {
    headers: { 'X-MCP-Key': process.env.MCP_INTERNAL_KEY, 'X-MCP-Token': d.access_token, 'X-MCP-Tool': 'list_posts' }
  })
  assert.equal(forbidden.status, 403)
  await api(path + '/revoke', { version: narrowed.version })
  assert.equal((await api('?status=REVOKED')).total, 1)
  assert.equal((await api(path)).revokeReason, 'ADMIN_REVOKE')
  await invalid(d.access_token)
  assert.equal((await refresh(d)).status, 400)
  await query(other.access_token)
}

async function query(token) {
  const client = new Client({ name: 'persistence-test', version: '1' })
  try {
    await client.connect(new StreamableHTTPClientTransport(new URL(resource), {
      requestInit: { headers: { Authorization: 'Bearer ' + token } }
    }))
    const result = await client.callTool({ name: 'list_taxonomy', arguments: {} })
    assert.ok(!result.isError, 'taxonomy denied')
    assert.deepEqual(JSON.parse(result.content[0].text), { categories: [{ id: 1, name: '未分类' }], tags: [] })
  } finally {
    await client.close()
  }
}
const invalid = async (token) => {
  const res = await fetch(resource, { headers: { Authorization: 'Bearer ' + token } })
  assert.equal(res.status, 401)
}
const refresh = (pair, extra = {}) => post('/token', {
  ...pair.client, refresh_token: pair.refresh_token, resource, grant_type: 'refresh_token', ...extra
})
try {
  await restart()
  const a = await login('client_secret_post')
  const b = await login('none', 'blog:read draft:write')
  await testManagement(b)
  await query(a.access_token)
  await restart()
  await query(a.access_token)
  await query(b.access_token)
  const headers = { 'X-MCP-Key': process.env.MCP_INTERNAL_KEY, 'X-MCP-Token': a.access_token, 'X-MCP-Tool': 'list_posts' }
  assert.equal((await fetch(admin + '/drafts', { headers })).status, 403)
  assert.equal((await fetch(admin + '/categoryAndTag', { headers: { ...headers, 'X-MCP-Key': 'wrong' } })).status, 403)
  assert.equal((await refresh(a, { client_secret: 'wrong' })).status, 400)
  assert.equal((await refresh(a, { scope: 'draft:write' })).status, 400)
  // 验证旧访问令牌失效，再重启并重用旧刷新令牌，检查撤销范围仅限于授权 A。
  const rotated = await refresh(a)
  assert.equal(rotated.status, 200, 'rotation')
  const next = await rotated.json()
  await invalid(a.access_token)
  await query(next.access_token)
  await restart()
  assert.equal((await refresh(a)).status, 400, 'refresh replay')
  await invalid(next.access_token)
  await query(b.access_token)
  assert.equal((await post('/revoke', { ...b.client, token: b.refresh_token })).status, 200)
  await restart()
  await invalid(b.access_token)
  assert.equal((await refresh(b)).status, 400)
  const c = await login('none', 'blog:read draft:read draft:write blog:publish')
  const writer = new Client({ name: 'draft-options', version: '1' })
  await writer.connect(new StreamableHTTPClientTransport(new URL(resource), {
    requestInit: { headers: { Authorization: 'Bearer ' + c.access_token } }
  }))
  const run = async (name, args) => {
    const response = await writer.callTool({ name, arguments: args })
    assert.ok(!response.isError, response.content[0].text)
    return JSON.parse(response.content[0].text)
  }
  const { id } = await run('create_draft', { title: 'options', content: 'body',
    appreciation: true, recommend: false, commentEnabled: true, top: true })
  const before = await run('get_draft', { id })
  assert.equal(before.commentEnabled, true)
  await run('update_draft', { id, version: before.version, commentEnabled: false })
  const after = await run('get_draft', { id })
  assert.equal(after.commentEnabled, false)
  assert.equal(after.appreciation, true)
  assert.equal(after.top, true)
  const loginResult = await fetch(admin + '/login', {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'fixture', password: 'fixture' })
  })
  const Authorization = (await loginResult.json()).data.token
  const grants = admin + '/mcp/authorizations'
  const page = await (await fetch(grants, { headers: { Authorization } })).json()
  const grant = page.data.list.find(row => row.clientId === c.client.client_id)
  const policyUrl = grants + '/' + grant.id + '/publish-policy'
  const setPolicy = async (publishPolicy, version, expected = 200) => {
    const res = await fetch(policyUrl, { method: 'PUT', headers: { Authorization, 'Content-Type': 'application/json' },
      body: JSON.stringify({ version, publishPolicy }) })
    assert.equal((await res.json()).code, expected)
  }
  const available = async () => (await writer.listTools()).tools.some(t => t.name === 'publish_draft')
  assert.equal(grant.publishPolicy, 'DISABLED')
  assert.equal(await available(), false)
  await setPolicy('INVALID', grant.version, 400)
  await setPolicy('APPROVAL', grant.version)
  await setPolicy('DIRECT', grant.version, 409)
  assert.equal(await available(), true)
  assert.equal((await run('publish_draft', { id, version: after.version })).approvalRequired, true)
  // 模拟旧客户端绕过 Node，Java 也必须拒绝审批模式下的直接发布。
  const attempt = await fetch(admin + '/draft/publish?' + new URLSearchParams({ id, version: after.version }), {
    method: 'POST', headers: { 'X-MCP-Key': process.env.MCP_INTERNAL_KEY,
      'X-MCP-Token': c.access_token, 'X-MCP-Tool': 'publish_draft' }
  })
  assert.equal(attempt.status, 403)
  await setPolicy('DISABLED', grant.version + 1)
  assert.equal(await available(), false)
  await setPolicy('DIRECT', grant.version + 2)
  assert.equal(await available(), true)
  assert.ok((await writer.callTool({ name: 'publish_draft', arguments: { id, version: before.version } })).isError)
  assert.ok((await run('publish_draft', { id, version: after.version, appreciation: false, recommend: true })).published)
  // 模拟 CMS 打开草稿后 AI 修改开关。旧页面提交应失败，刷新后可连同正文一次保存。
  const defaultsUrl = admin + '/mcp/publish-defaults'
  const defaults = async () => (await (await fetch(defaultsUrl, { headers: { Authorization } })).json()).data
  const saveDefaults = async data => (await (await fetch(defaultsUrl, {
    method: 'PUT', headers: { Authorization, 'Content-Type': 'application/json' }, body: JSON.stringify(data)
  })).json()).code
  const original = await defaults()
  const allOn = { version: original.version, appreciation: true, recommend: true, commentEnabled: true, top: true }
  assert.equal(await saveDefaults({ ...allOn, top: 'false' }), 400)
  assert.equal(await saveDefaults({ version: original.version }), 400)
  assert.equal(await saveDefaults(allOn), 200)
  assert.equal(await saveDefaults(original), 409)
  const direct = await fetch(admin + '/blog', {
    method: 'POST', headers: { Authorization, 'Content-Type': 'application/json' },
    body: JSON.stringify({ title: 'direct defaults', content: 'test', words: 4, cate: 1, tagList: [],
      published: true, password: '', top: false })
  })
  assert.equal((await direct.json()).code, 200)
  const second = await run('create_draft', { title: 'CMS', content: 'body', recommend: false, top: false })
  const initial = await run('get_draft', { id: second.id })
  assert.equal(initial.appreciation, true)
  assert.equal(initial.recommend, false)
  assert.equal(initial.commentEnabled, true)
  assert.equal(initial.top, false)
  // 修改全站默认值后，再次读取同一草稿，选项和版本都应保留。
  assert.equal(await saveDefaults({ ...original, version: (await defaults()).version }), 200)
  assert.deepEqual(await run('get_draft', { id: second.id }), initial)
  await run('update_draft', { id: second.id, version: initial.version, top: true })
  const finish = async version => (await (await fetch(admin + '/draft/finish?version=' + version, {
    method: 'POST', headers: { Authorization, 'Content-Type': 'application/json' },
    body: JSON.stringify({ id: second.id, title: 'CMS', content: 'edited', cate: 1, published: true, tagList: [] })
  })).json()).code
  assert.notEqual(await finish(initial.version), 200)
  assert.equal(await finish((await run('get_draft', { id: second.id })).version), 200)
  await writer.close()
  const responses = await Promise.all([refresh(c), refresh(c)])
  assert.deepEqual(responses.map(r => r.status).sort(), [200, 400])
  // 并发重用刷新令牌会撤销整个授权，连第一次轮换出的令牌也不能再用。
  await invalid((await responses.find(r => r.ok).json()).access_token)
} finally {
  child?.kill()
}
