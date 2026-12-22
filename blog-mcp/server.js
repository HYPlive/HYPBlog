import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { fileURLToPath } from 'node:url'

import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { createBlogServer, getAdminUrl } from './blog.js'
import { z } from 'zod'

const base = getAdminUrl()
const { server, api, tool } = createBlogServer({
  base,
  getToken: () => process.env.HYPBLOG_TOKEN?.trim()
})

// 临时授权：同一进程只允许打开一个窗口，JWT 不进入工具参数或返回值。
let prompting = false

async function promptForToken() {
  const script = fileURLToPath(new URL('./prompt-token.ps1', import.meta.url))
  const { SystemRoot, TEMP, TMP } = process.env
  const { stdout } = await promisify(execFile)(
    SystemRoot + '/System32/WindowsPowerShell/v1.0/powershell.exe',
    ['-NoProfile', '-STA', '-ExecutionPolicy', 'RemoteSigned', '-File', script, base.href],
    { windowsHide: true, timeout: 120000, env: { SystemRoot, TEMP, TMP }, maxBuffer: 16384 }
  ).catch(() => {
    throw new Error('本机授权窗口无法打开或已超时，未更新凭据')
  })
  return stdout.trim()
}

async function temporaryAuth({ action }) {
  if (prompting) {
    throw new Error('已有授权窗口打开')
  }
  if (action === 'clear') {
    delete process.env.HYPBLOG_TOKEN
    return { cleared: true }
  }
  if (process.platform !== 'win32') {
    throw new Error('本机授权窗口仅支持 Windows')
  }
  prompting = true
  try {
    const jwt = await promptForToken()
    if (!jwt) {
      return { cancelled: true }
    }
    if (!/^[\w-]+\.[\w-]+\.[\w-]+$/.test(jwt)) {
      throw new Error('JWT 格式错误，未更新凭据')
    }

    // 先验证读取权限，再替换进程中的凭据。取消或失败时保留原有凭据。
    await api('categoryAndTag', { token: jwt })
    process.env.HYPBLOG_TOKEN = jwt
    return { readVerified: true, scope: 'MCP 进程' }
  } finally {
    prompting = false
  }
}

tool(
  'temporary_auth',
  '仅在用户明确要求临时登录或清除授权时调用。login 打开本机 Windows 密码框，clear 清除此进程的 JWT。不要在聊天中索取 JWT。',
  {
    action: z.enum(['login', 'clear'])
  },
  false,
  temporaryAuth
)

// 标准输出专用于 MCP 协议消息，调试日志应写到标准错误。
await server.connect(new StdioServerTransport())
