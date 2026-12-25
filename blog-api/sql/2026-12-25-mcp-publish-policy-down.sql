-- 回滚前停止 MCP 服务。旧版按 Scope 直接发布，先收回受限授权的发布权限。
UPDATE mcp_authorization
SET scopes=JSON_REMOVE(scopes, JSON_UNQUOTE(JSON_SEARCH(scopes,'one','blog:publish'))),
    version=version+1
WHERE publish_policy <> 'DIRECT' AND JSON_CONTAINS(scopes, JSON_QUOTE('blog:publish'));
ALTER TABLE mcp_authorization DROP COLUMN publish_policy;
