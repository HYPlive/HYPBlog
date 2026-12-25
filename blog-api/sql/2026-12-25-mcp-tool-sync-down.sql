-- 回滚前停用已下线工具，避免旧版服务重新开放。
UPDATE mcp_tool SET enabled=0 WHERE registered=0;
ALTER TABLE mcp_tool DROP COLUMN registered;
