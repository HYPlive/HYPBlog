-- 已登记工具在首次同步前继续沿用原开关。
ALTER TABLE mcp_tool ADD COLUMN registered BIT(1) NOT NULL DEFAULT b'1'
    COMMENT '当前 MCP 完整工具清单中是否存在' AFTER enabled;
