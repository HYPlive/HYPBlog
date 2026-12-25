# HYPBlog 远程 MCP（第一阶段）

博客继续按现有方式手动部署 JAR。远程 MCP 是另一个 Node.js 22+ 进程，负责 Streamable HTTP 和 OAuth。两者可运行在同一台 Linux 主机。无需 Docker、Windows 授权脚本或共享管理员 JWT。以下目录、域名、账号均为示例，请换成实际值。

## 在开发机试用

在 blog-mcp 目录执行：

```powershell
npm ci --ignore-scripts
npm test
npm run remote
```

在另一个终端检查：

```powershell
Invoke-RestMethod http://127.0.0.1:3100/healthz
Invoke-RestMethod http://127.0.0.1:3100/.well-known/oauth-protected-resource/mcp
Invoke-RestMethod http://127.0.0.1:3100/.well-known/oauth-authorization-server
```

默认 MCP 地址为 http://127.0.0.1:3100/mcp 。未登录访问应返回 401 和 WWW-Authenticate。健康检查只验证进程，不验证后台或账户。此时可使用配置了 OAuth 的客户端连接本机服务。实际登录需要先启动带草稿快照接口的 blog-api，从服务所在主机能访问 http://127.0.0.1:8090/admin 。本地 STDIO 仍使用 node server.js，两个入口不能互换。

## OAuth 持久化

先执行 `docs/sql/2026-12-24-mcp-management-up.sql`。该目录已由 Git 忽略，新环境请另外携带迁移脚本。使用相同配置启动新版 Java 和 Node，Node 日志应显示 `OAuth: MySQL via blog-api`。不配置密钥时继续使用旧内存模式。持久化模式下数据库故障不会降级到内存。

- 开发环境使用同一系统用户的 `~/.hypblog/mcp-dev.key`。本机默认地址为 `http://127.0.0.1:3100`，Java 仅在 dev 且非 prod 时读取文件。文件保存一次生成的随机服务密钥，限制为本人可读，不要提交或作为附件分享。
- 生产环境在两个进程中分别注入同一份独立的 `MCP_INTERNAL_KEY`（至少 32 字节随机数据经 Base64 编码）和相同的 `MCP_PUBLIC_ORIGIN`，例如 `https://mcp.example.com`。使用服务管理器的受限环境文件。不要使用开发密钥、博客密码或 JWT 作为服务密钥。Java 与 MCP 必须同机，Java 的 /internal/mcp/ 路径不要代理到公网。
- 首次迁移时需重新授权一次。客户端注册、授权及令牌摘要存储在 MySQL，授权表单、一次性授权码和 HTTP 会话仍在内存中。进程重启后客户端需重新初始化 HTTP 会话，已完成且未过期的授权可以继续使用。更换服务密钥后，使用 client_secret_post 的应用需要重新注册。
- 在 blog-api 目录用 PowerShell 执行 `$env:HYPBLOG_MCP_IT='1'; mvn "-Dtest=McpPersistenceIT" test` 可进行集成测试。需要本地 dev 数据库账号能创建和删除临时库，以及已安装 Node 依赖。测试只在随机命名的独立库内创建模拟用户和授权，完成后删除该库。

## 工具自动同步

基础表建立后执行一次 `blog-api/sql/2026-12-25-mcp-tool-sync-up.sql`。先启动新版 Java 后端，再启动 Node。持久化模式启动时向同机 Java 服务提交全量清单，同步失败时停止启动。共用数据库的实例应部署同一份工具定义。

在 `blog-mcp/blog.js` 的 `register` 调用中定义名称、显示名、风险、权限组、描述、参数和处理函数。新增业务接口仍需配置 Java 路径和权限校验。重启 Node 后在 CMS 工具管理中启用。更新描述保留开关，风险升级、权限声明变化和重新上线需要重新启用。下线记录保留历史 ID。

## 手动发布

1. 在 blog-api 目录执行 mvn "-Dtest=DraftWorkflowTest" package。备份旧版本，用平时的上传方式部署 target/blog-api-0.0.1.jar。检查生产配置和外部密钥，按原方式指定 prod 启动，确认已有草稿 status 字段。请勿公开 JAR 内的配置或把生产配置发给 AI。
2. 如需重新打包 MCP，在仓库根目录执行以下命令。只打包远程服务必需的文件。

```powershell
tar -czf blog-api/target/blog-mcp-remote.tar.gz -C blog-mcp package.json package-lock.json remote.js http.js oauth.js persistence.js consent.js blog.js audit.js REMOTE.md
```

3. 上传 blog-mcp-remote.tar.gz 到服务器。以下示例假定已建立 /opt/hypblog-mcp 目录，并由普通部署用户拥有。在该目录解压并安装锁定版本依赖。

```bash
cd /opt/hypblog-mcp
tar -xzf ~/blog-mcp-remote.tar.gz
node -v
npm ci --omit=dev --ignore-scripts
command -v node
```

4. 设置服务启动参数。示例为 /etc/hypblog-mcp.env，使用实际域名和同机 Java 后台端口。该文件只保存配置，不需要账号、密码或 HYPBLOG_TOKEN。

```ini
MCP_PORT=3100
MCP_PUBLIC_ORIGIN=https://mcp.example.com
HYPBLOG_ADMIN_URL=http://127.0.0.1:8090/admin
MCP_TRUST_PROXY=1
```

- MCP_PUBLIC_ORIGIN 必须是独立 HTTPS 站点的根地址，不能带 /mcp。只有本机调试允许 HTTP。生产时不要使用默认值。
- HYPBLOG_ADMIN_URL 必须指向你控制的后台，授权页提交的管理员账号和密码将由本服务转给该地址的 login 接口。远程后台必须用 HTTPS。本机直连时确认是否需要反代前缀。
- MCP_TRUST_PROXY=1 只用于可信本机代理覆盖客户端 IP 的情况。
- 动态注册默认接受原生应用的回环回调地址。云端客户端需要设置 MCP_REDIRECT_URIS，用英文逗号分隔可信应用的完整 HTTPS 回调地址，逐个精确匹配。不要根据未核实的授权请求放行地址。当前不支持自定义 scheme。
- 直接从浏览器 JS 发起 MCP 请求时，设置 MCP_BROWSER_ORIGINS 为允许的完整 Origin 列表（协议、域名和可选端口，英文逗号分隔）。这和 OAuth 回调地址是两个配置。原生客户端通常无需设置。

5. 用独立的非特权账号运行进程。以下为可选的 systemd 单元 /etc/systemd/system/hypblog-mcp.service，将 User 和 node 路径改为实际值。

```ini
[Unit]
Description=HYPBlog remote MCP
After=network.target

[Service]
User=ubuntu
WorkingDirectory=/opt/hypblog-mcp
EnvironmentFile=/etc/hypblog-mcp.env
ExecStart=/usr/bin/node /opt/hypblog-mcp/remote.js
Restart=on-failure
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now hypblog-mcp
sudo systemctl status hypblog-mcp
```

6. 为 MCP 独立域名配置 DNS 和 HTTPS 证书。将以下 location 放入对应的 Nginx HTTPS server 内。代理整个站点，让授权、发现、注册、刷新、撤销端点都可达。不要只转发 /mcp。3100 只监听本机，无需在安全组开放。

```nginx
location / {
    proxy_pass http://127.0.0.1:3100;
    proxy_http_version 1.1;
    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto https;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 3600s;
    client_max_body_size 2m;
    access_log off;
}
```

检查 nginx -t 通过后再重载。避免代理、APM 记录请求体、Cookie、Authorization、授权码和查询参数。用公网域名检查 /healthz、发现端点和未授权的 /mcp，再为客户端添加地址。

## 客户端与权限

Codex 示例（可与本地 hypblog 配置并存，实际使用时替换示例域名）：

```toml
[mcp_servers.hypblog_remote]
url = "https://mcp.example.com/mcp"
tool_timeout_sec = 180
```

在项目根目录运行 `codex mcp login hypblog_remote --scopes blog:read,draft:read,draft:write`，或使用客户端的登录按钮。只在自己部署的正确 HTTPS 域名上输入管理员凭据。核对应用、回调，手动勾选创建草稿后授权。先查分类，再创建一篇明确标记的测试草稿并按 ID 回读。无需把 JWT 粘贴到客户端。

| Scope | 功能 |
| --- | --- |
| blog:read | 已完成文章列表和全文，包含非公开文章 |
| draft:read | 草稿列表及快照 |
| draft:write | 创建草稿。修改还需 draft:read |
| blog:publish | 还需 draft:read 和发布策略许可。新授权默认禁止发布。 |

数据库模式升级前先执行 `blog-api/sql/2026-12-25-mcp-publish-policy-up.sql` 一次，已有发布权限的有效授权保留直接发布。新安装在 MCP 基础建表后执行同一脚本。管理入口为 CMS → MCP 管理 → 授权应用 → 发布策略。审批发布由管理员进入草稿箱手动发布。撤掉发布权限会重置策略。回滚脚本会先移除受限授权的发布 Scope，避免旧版恢复直接发布。

任一授权都包括分类标签查询。无 scope 请求默认只读文章。表单默认只勾选申请的读取权限。授予 blog:read 和 draft:write 时还可使用 write_blog 模板。远程模式没有 temporary_auth。仅将发布权授予可信客户端。客户端表单不能证明真人身份，未实现独立后台审批，不支持表单时请在 CMS 手动发布。

## 第一阶段边界

- 使用已安装的官方 SDK（协议版本 2025-11-25），支持授权码、PKCE S256、动态注册、resource 绑定、刷新令牌轮换和 /revoke。客户端需支持 Streamable HTTP、OAuth 动态注册和资源标识，授权和换令牌使用完整 MCP URL。支持 none 或 client_secret_post；尚未接入 CIMD 或任意第三方登录服务。
- 管理员密码只转交博客登录接口，后端返回的 JWT 保留在当前授权服务内存中。对外签发独立的不透明令牌，访问令牌最多 15 分钟，刷新期限不超过博客 JWT 有效期和 7 天。刷新或撤销后旧 MCP 会话关闭，客户端应重新初始化。清除客户端缓存不等同于调用 /revoke。
- 单实例运行，客户端注册有效期 30 天。内存模式重启会清空授权，客户端缓存旧注册信息时报 invalid_client，请移除旧连接并重新添加、授权。
- 持久化模式只在首次交换授权码时验证管理员 JWT。后续工具调用由 Java 复核服务密钥、访问令牌、当前用户角色、授权范围和请求路径。后台管理页面、审计、跨客户端幂等和独立审批留待后续。

