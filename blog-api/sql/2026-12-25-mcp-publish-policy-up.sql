-- 先执行 MCP 基础建表脚本。一次性升级，新授权默认禁止发布。
ALTER TABLE mcp_authorization ADD COLUMN publish_policy
    ENUM('DISABLED','APPROVAL','DIRECT') NOT NULL DEFAULT 'DISABLED' AFTER scopes;

-- 仅迁移现有有效管理员授权，保留原来已授予的直接发布能力。
UPDATE mcp_authorization a
JOIN mcp_client c ON c.client_id=a.client_id
JOIN `user` u ON u.id=a.user_id
SET a.publish_policy='DIRECT', a.version=a.version+1
WHERE a.status='ACTIVE' AND c.status='ACTIVE' AND BINARY u.role='ROLE_admin'
  AND LEAST(a.expire_time,c.expire_time)>NOW(3)
  AND JSON_CONTAINS(a.scopes, JSON_ARRAY('draft:read','blog:publish'));
