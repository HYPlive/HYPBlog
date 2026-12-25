import { AsyncLocalStorage } from 'node:async_hooks'

const calls = new AsyncLocalStorage()

// 业务层只补充固定结果码和数字 ID，绝不传递执行参数、响应正文或异常文本。
export function markOutcome(outcome, id) {
  const call = calls.getStore()
  if (!call) return
  call.outcome = outcome
  if (Number.isSafeInteger(id) && id > 0) call.targetId = id
}

export function auditError(outcome, message) {
  markOutcome(outcome)
  return new Error(message)
}

// 在 SDK 分发前建立独立上下文，覆盖 SDK 提前拒绝的工具和参数。同一会话可并发调用。
export function attachAudit(transport, { base, internalKey, grantId, toolState }) {
  const receive = transport.onmessage
  const send = transport.send.bind(transport)
  transport.onmessage = (message, extra) => {
    if (message.method !== 'tools/call' || message.id == null) return receive(message, extra)
    const { name, arguments: args } = message.params ?? {}
    const tool = typeof name === 'string' && /^[a-z_]{1,100}$/.test(name) ? name : 'unknown'
    const call = { id: message.id, start: performance.now(), tool, outcome: toolState(tool, args) }
    if (['get_article', 'get_draft', 'update_draft', 'publish_draft'].includes(tool)
        && Number.isSafeInteger(args?.id) && args.id > 0) call.targetId = args.id
    return calls.run(call, () => receive(message, extra))
  }

  // 只在最终回复时写一次。发布确认过程中发出的反向请求、通知均不算新调用。
  transport.send = async (message, options) => {
    const call = calls.getStore()
    if (call && !call.done && message.id === call.id && !message.method) {
      call.done = true
      const { tool, targetId, outcome } = call
      const duration = Math.round(performance.now() - call.start)
      try {
        const response = await fetch(new URL('/internal/mcp/audit', base), {
          method: 'POST', redirect: 'error', signal: AbortSignal.timeout(2000),
          headers: { 'Content-Type': 'application/json', 'X-MCP-Key': internalKey },
          body: JSON.stringify({ grantId, tool, targetId, outcome, duration })
        })
        if (!response.ok) throw new Error()
      } catch {
        // 业务写入可能已提交。日志故障不能让客户端误以为创建失败而重复提交。
        console.warn('MCP 操作日志写入失败')
      }
    }
    return send(message, options)
  }
}
