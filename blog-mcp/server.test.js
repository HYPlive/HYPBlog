import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'node:http'
import { fileURLToPath } from 'node:url'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import { ElicitRequestSchema } from '@modelcontextprotocol/sdk/types.js'

test('project launch works without credentials and fails closed on calls', async t => {
  const client = new Client({ name: 'test', version: '1' })
  t.after(() => client.close())
  await client.connect(new StdioClientTransport({
    command: 'node', args: ['blog-mcp/server.js'], cwd: fileURLToPath(new URL('../', import.meta.url)),
    env: { HYPBLOG_TOKEN: '' }
  }))
  const result = await client.callTool({ name: 'list_taxonomy', arguments: {} })
  assert.equal(result.isError, true)
  assert.match(result.content[0].text, /HYPBLOG_TOKEN/)
})

test('stdio client → MCP → mock admin API', async t => {
  let draft, version = 'v1', publishCount = 0, accept = false
  const category = { id: 1, name: 'Java' }
  const tags = [{ id: 2, name: 'JVM' }]
  const api = createServer(async (req, res) => {
    assert.equal(req.headers.authorization, 'test-token')
    const url = new URL(req.url, 'http://localhost')
    let text = ''
    req.setEncoding('utf8')
    for await (const chunk of req) text += chunk
    const send = (data, code = 200) => res.end(JSON.stringify({ data, code }))
    switch (req.method + ' ' + url.pathname) {
      case 'GET /admin/categoryAndTag': return send({ categories: [category], tags })
      case 'POST /admin/draft':
      case 'PUT /admin/draft': {
        const body = JSON.parse(text)
        assert.equal(body.cate, 1)
        assert.deepEqual(body.tagList, [2])
        if (req.method === 'PUT') {
          assert.equal(url.searchParams.get('version'), version)
          version = 'v2'
        }
        draft = { ...body, id: 7, status: 'DRAFT', category, tags, password: 'hidden' }
        return send(7)
      }
      case 'POST /admin/draft/snapshot': return send({ draft, version })
      case 'GET /admin/drafts': return send({ drafts: { list: [draft], total: 1 } })
      case 'GET /admin/blog': return send(draft)
      case 'GET /admin/blogs': return send({ blogs: { list: [draft], total: 1 } })
      case 'POST /admin/draft/publish':
        assert.equal(url.searchParams.get('version'), version)
        assert.equal(url.searchParams.get('recommend'), 'true')
        assert.equal(url.searchParams.get('appreciation'), 'false')
        assert.equal(url.searchParams.has('top'), false)
        assert.equal(url.searchParams.has('commentEnabled'), false)
        publishCount++
        draft.status = 'FINISHED'
        return send(7)
      default: return send(null, 404)
    }
  })
  await new Promise(resolve => api.listen(0, '127.0.0.1', resolve))
  t.after(() => api.close())
  const client = new Client({ name: 'test', version: '1' }, { capabilities: { elicitation: { form: {} } } })
  client.setRequestHandler(ElicitRequestSchema, req => {
    assert.match(req.params.message, /草稿 #7/)
    return accept ? { action: 'accept', content: { publish: true } } : { action: 'decline' }
  })
  t.after(() => client.close())
  await client.connect(new StdioClientTransport({
    command: process.execPath, args: [fileURLToPath(new URL('server.js', import.meta.url))],
    env: { HYPBLOG_TOKEN: 'test-token', HYPBLOG_ADMIN_URL: 'http://127.0.0.1:' + api.address().port + '/admin' }
  }))
  const call = (name, args) => client.callTool({ name, arguments: args })
  async function ok(name, args) {
    const result = await call(name, args)
    assert.ok(!result.isError, result.content[0].text)
    assert.ok(!result.content[0].text.includes('hidden'))
    return JSON.parse(result.content[0].text)
  }
  assert.ok((await client.listTools()).tools.some(tool => tool.name === 'temporary_auth'))
  assert.equal((await client.listPrompts()).prompts[0].name, 'write_blog')
  assert.deepEqual((await ok('list_taxonomy', {})).tags, tags)
  const input = { title: '测试', content: '# 文章', categoryId: 1, tagIds: [2] }
  Object.assign(input, { appreciation: true, commentEnabled: true, recommend: false, top: true })
  assert.equal((await ok('create_draft', input)).id, 7)
  assert.equal((await ok('list_posts', { kind: 'drafts' })).total, 1)
  const first = await ok('get_draft', { id: 7 })
  assert.equal(first.appreciation, true)
  await ok('update_draft', { id: 7, version: first.version, title: '更新', commentEnabled: false })
  assert.equal(draft.appreciation, true)
  assert.equal(draft.commentEnabled, false)
  assert.equal(draft.top, true)
  assert.equal(draft.content, input.content)
  const args = { id: 7, version: first.version, recommend: true, appreciation: false }
  assert.ok((await call('publish_draft', args)).isError)
  args.version = version
  assert.equal((await ok('publish_draft', args)).published, false)
  assert.equal(publishCount, 0)
  accept = true
  assert.equal((await ok('publish_draft', args)).published, true)
  assert.ok((await call('publish_draft', args)).isError)
  assert.equal(publishCount, 1)
  assert.equal((await ok('get_article', { id: 7 })).title, '更新')
  assert.equal((await ok('list_posts', { kind: 'blogs' })).items[0].id, 7)
  assert.deepEqual(await ok('temporary_auth', { action: 'clear' }), { cleared: true })
  assert.ok((await call('list_taxonomy', {})).isError)
})
