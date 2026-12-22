# HYPBlog MCP

支持两种接入方式，共用文章和草稿工具。远程模式通过 Streamable HTTP 和 OAuth 授权接入，请看 [远程服务与手动部署](REMOTE.md)。以下说明适用于本机 Node.js 22+ 的 stdio 模式。两个入口都复用 blog-api，无需 DeepSeek 或数据库凭据。

## Windows 桌面临时授权（推荐）

先启动新版 blog-api。默认后台为 http://127.0.0.1:8090/admin 。重新启动 MCP 加载新工具后，在 Codex 中说“调用 hypblog 的 temporary_auth 临时登录”。仅在本机弹出的密码框内粘贴管理员 JWT，确认地址后选择验证并授权。不要把令牌发到聊天中，也不要单独运行 prompt-token.ps1（其输出由 MCP 私有管道接收）。窗口两分钟后超时。Windows PowerShell 子进程使用 RemoteSigned，不修改用户或系统策略。

分类接口验证读取成功后，服务仅在当前 MCP 进程设置 HYPBLOG_TOKEN。可调用 temporary_auth 的 clear 操作提前清除。关掉该进程后再次使用需重新授权。清除本地凭据不会撤销已签发的 JWT。开发和生产默认签发有效期为 7 天，过期后重新登录后台并再次临时授权即可。

## 通过启动环境连接（备选）

1. 启动或部署本次修改后的 blog-api，使用原有 MySQL 和 Redis。无需迁移数据库。旧接口无法返回新草稿 ID，也不支持版本校验。
2. 本机已安装依赖。新环境从仓库根目录运行 `npm ci --prefix blog-mcp --ignore-scripts --cache ./.npm-cache`。使用项目缓存可避免 Windows 上全局缓存目录不可写导致的 EPERM。
3. 登录自己的博客管理端，从管理员登录响应的 `data.token` 取得原始 JWT。不要把令牌粘进聊天、提交到 Git 或写在命令行参数里。服务会将其原样放入 Authorization 请求头。该令牌具备管理员权限，仅用于信任的项目和进程。
4. 为启动 Codex 的进程提供 `HYPBLOG_TOKEN` 和 `HYPBLOG_ADMIN_URL`。默认地址为 `http://127.0.0.1:8090/admin`。远程必须用 HTTPS，填写实际管理 API 前缀（包含 /admin，不是 CMS 页面），不跟随重定向。令牌过期后重新登录并重启 MCP。
5. 从仓库根目录打开受信任的项目。项目配置位于 `.codex/config.toml`。重启 Codex 后用 `/mcp` 查看 hypblog，CLI 可用 `codex mcp get hypblog` 查看配置。配置存在只表示注册成功，第一次读取分类成功后才表示后台连通。

PowerShell 临时启动 CLI 的例子（在仓库根目录执行，密钥只保留在进程环境中）：

```powershell
$env:HYPBLOG_ADMIN_URL = 'http://127.0.0.1:8090/admin'
$secret = Read-Host '管理员 JWT' -AsSecureString
try {
    $env:HYPBLOG_TOKEN = [System.Net.NetworkCredential]::new('', $secret).Password
    codex
} finally {
    Remove-Item Env:HYPBLOG_TOKEN -ErrorAction SilentlyContinue
    $secret.Dispose()
}
```

已经打开的桌面应用不会继承另一个终端设置的变量。桌面版需要在启动它的环境中配置同名变量，完全退出后重新打开项目。不要同时注册两份同名服务。

## 建议按顺序试用

- “用 hypblog 列出分类和最近五篇文章，只读。”
- “根据项目的草稿功能写一篇中文教程，去除敏感信息，存草稿并告诉我 ID。”
- “读取草稿 7，扩写第二节，保留其他字段，保存后给我预览。”
- “公开发布我刚核对的版本，开启评论，不推荐、不置顶。”

| 工具 | 行为 |
| --- | --- |
| list_posts | kind 选 blogs 或 drafts，支持 title、categoryId、pageNum、pageSize |
| get_article | 按 id 读取已完成文章，可能包含私密文章内容 |
| list_taxonomy | 返回可选分类和标签 |
| create_draft | title 和 content 必填，可传 description、firstPicture、categoryId、tagIds。无分类时沿用后端的未分类逻辑 |
| get_draft | 读取 Markdown 与 version |
| update_draft | id、version 和变更字段。正文按全文替换，空标签数组清空标签 |
| publish_draft | id、version 和可选布尔值 commentEnabled、recommend、top，默认均关闭 |

支持 MCP Prompts 的客户端可使用 write_blog(topic)。普通聊天直接要求 Codex 写作即可。读取的内容会进入模型上下文，请勿提交敏感资料。

发布前核对全文。服务会通过 MCP 表单请求确认公开发布，必须勾选并接受。拒绝、超时或客户端不支持表单时不会发起发布，可在 CMS 草稿箱操作。确认由 MCP 客户端和服务执行，后台仍信任有权限的管理员请求。后端对同一条 DRAFT 加锁并校验版本，避免发布后重复提交或覆盖新内容。网络中断后先查询状态，再决定是否重试。没有提供删除或任意 HTTP 请求工具。

## 测试

从 blog-mcp 目录运行 `node --test`，使用真实 stdio 客户端和本地模拟 HTTP 后台。从 blog-api 目录运行 `mvn -Dtest=DraftWorkflowTest test` 验证发布逻辑。测试不连接生产数据库。
