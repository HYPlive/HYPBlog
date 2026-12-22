import { randomBytes } from 'node:crypto'

export const permissions = {
  'blog:read': '读取文章（含非公开内容）',
  'draft:read': '读取草稿全文',
  'draft:write': '创建草稿，配合草稿读取权限可修改草稿',
  'blog:publish': '允许申请公开发布草稿（需要草稿读取权限）'
}

function escape(value) {
  return String(value).replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}

// 客户端名称由第三方提供，必须同时展示实际接收授权码的地址。
export function showConsent(res, request, nonce) {
  const { client, params, scopes } = request
  const choices = scopes
    .map(
      (scope) => `<label class="scope">
    <input type="checkbox" name="scope" value="${scope}" ${
        scope.endsWith(':read') ? 'checked' : ''
      }>
    ${permissions[scope]}</label>`
    )
    .join('')
  const styleNonce = randomBytes(16).toString('base64')
  res.set('Referrer-Policy', 'strict-origin')
  // 部分浏览器会对表单提交后的 303 重定向继续应用 form-action。
  const callbackOrigin = new URL(params.redirectUri).origin
  res.set(
    'Content-Security-Policy',
    `default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self' ${callbackOrigin}; style-src 'nonce-${styleNonce}'`
  )
  res.type('html').send(`<!DOCTYPE html>
<html lang="zh-CN"><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>授权访问 HYPBlog</title>
<style nonce="${styleNonce}">
*{box-sizing:border-box}body{margin:0;padding:4vh 16px;background:#f3f6fb;color:#182944;font:16px/1.6 system-ui}
main{max-width:540px;margin:auto;background:white;border:1px solid #dce4ee;padding:clamp(18px,5vw,36px);border-radius:18px}
small{color:#13645b;font-weight:700;letter-spacing:.1em}h1{font-size:24px;margin:.4em 0}
p{font-size:14px;color:#4b5a70;overflow-wrap:anywhere}code{display:block;background:#f3f6fb;padding:8px}
label{display:block;margin:10px 0}.field{width:100%;padding:10px;border-radius:6px;border:1px solid #9baabd;font:inherit}
.scope{display:flex;align-items:baseline;gap:8px}input{accent-color:#13645b}fieldset{margin:22px 0 12px;padding:0;border:0}
button{font:inherit;border:0;background:#e9eef5;color:inherit;padding:10px 16px;border-radius:8px;cursor:pointer}
button:first-child{background:#13645b;color:white;margin-right:12px}
</style>
<main><small>HYPBlog / MCP</small><h1>授权访问博客</h1>
<p>应用自报名称 <bdi>${escape(client.client_name || '未命名应用')}</bdi><br>客户端 ID ${escape(
    client.client_id
  )}</p>
<p>请核对回调地址。仅在你主动发起连接并信任该应用时授权。<code>${escape(
    params.redirectUri
  )}</code></p>
<form method="post" action="/consent">
<input type="hidden" name="nonce" value="${nonce}">
<label>博客管理员账号<input class="field" name="username" autocomplete="username" required maxlength="128"></label>
<label>密码<input class="field" type="password" name="password" autocomplete="current-password" required maxlength="512"></label>
<fieldset><legend>允许的操作</legend>${choices}</fieldset>
<p>授权包含查询分类和标签。发布确认由客户端展示，请只向可信应用授权发布。登录信息由本服务转交博客后台，应用只获得授权令牌。</p>
<button name="decision" value="allow">登录并授权</button><button name="decision" value="deny" formnovalidate>拒绝</button>
</form></main></html>`)
}
