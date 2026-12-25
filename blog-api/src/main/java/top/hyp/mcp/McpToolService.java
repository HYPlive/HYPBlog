package top.hyp.mcp;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import top.hyp.util.JacksonUtils;

import java.util.*;

@Service
@RequiredArgsConstructor
public class McpToolService {
    private final JdbcTemplate db;
    private static final List<String> RISKS = Arrays.asList("READ", "WRITE", "HIGH");

    public static class Definition {
        public String toolName, displayName, description, riskLevel;
        public String[][] requiredScopes;
    }

    // 先验证整批清单。拒绝空清单、重复标识和未知权限，避免错误请求批量下线工具。
    private void validate(Definition tool) {
        if (tool == null || tool.toolName == null || !tool.toolName.matches("[a-z][a-z0-9_]{0,99}")
                || !StringUtils.hasText(tool.displayName) || tool.displayName.length() > 100
                || !StringUtils.hasText(tool.description) || tool.description.length() > 500
                || !RISKS.contains(tool.riskLevel) || tool.requiredScopes == null || tool.requiredScopes.length == 0) {
            throw new IllegalArgumentException("工具定义不完整");
        }
        for (String[] group : tool.requiredScopes) {
            if (group == null || group.length == 0 || !McpAuthorizationService.SCOPES.containsAll(Arrays.asList(group))) {
                throw new IllegalArgumentException("工具权限无效");
            }
        }
    }

    @Transactional
    public void sync(List<Definition> tools) {
        if (tools == null || tools.isEmpty()) throw new IllegalArgumentException("工具清单为空");
        Map<String, Definition> incoming = new LinkedHashMap<>();
        for (Definition tool : tools) {
            validate(tool);
            if (incoming.put(tool.toolName, tool) != null) throw new IllegalArgumentException("工具名称重复");
        }

        // 与后台开关操作串行化。按唯一名称匹配，保留历史 ID，未变更的记录不刷新更新时间。
        List<Map<String, Object>> existing = db.queryForList(
                "SELECT tool_name,risk_level,CAST(required_scopes AS CHAR) AS scopes FROM mcp_tool ORDER BY id FOR UPDATE");
        for (Map<String, Object> row : existing) {
            String name = (String) row.get("tool_name");
            Definition tool = incoming.remove(name);
            if (tool == null) {
                db.update("UPDATE mcp_tool SET registered=0,enabled=0 WHERE tool_name=? AND registered=1", name);
                continue;
            }
            // 权限要求改变或风险升级后需要管理员重新启用；文案更新保留原开关。
            String[][] previous = JacksonUtils.readValue((String) row.get("scopes"), String[][].class);
            boolean review = RISKS.indexOf(tool.riskLevel) > RISKS.indexOf(row.get("risk_level"))
                    || !Arrays.deepEquals(previous, tool.requiredScopes);
            db.update("UPDATE mcp_tool SET display_name=?,description=?,required_scopes=?,risk_level=?,"
                    + "enabled=IF(registered=0 OR ?,0,enabled),registered=1 WHERE tool_name=?",
                    tool.displayName, tool.description, JacksonUtils.writeValueAsString(tool.requiredScopes),
                    tool.riskLevel, review, name);
        }
        for (Definition tool : incoming.values()) {
            db.update("INSERT INTO mcp_tool(tool_name,display_name,description,required_scopes,risk_level,enabled,registered)"
                    + " VALUES(?,?,?,?,?,0,1)", tool.toolName, tool.displayName, tool.description,
                    JacksonUtils.writeValueAsString(tool.requiredScopes), tool.riskLevel);
        }
    }

    /** 从主库读取开关，未登记的工具默认不可用。权限描述只用于展示，实际 Scope 由过滤器校验。 */
    public List<String> enabledNames() {
        return db.queryForList("SELECT tool_name FROM mcp_tool WHERE registered=1 AND enabled=1 ORDER BY id", String.class);
    }

    public List<Map<String, Object>> list() {
        return db.query("SELECT id,tool_name,display_name,description,required_scopes,risk_level,registered,enabled,update_time "
                + "FROM mcp_tool ORDER BY id", (rs, index) -> {
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("id", rs.getLong("id"));
            tool.put("toolName", rs.getString("tool_name"));
            tool.put("displayName", rs.getString("display_name"));
            tool.put("description", rs.getString("description"));
            tool.put("requiredScopes", JacksonUtils.readValue(rs.getString("required_scopes"), String[][].class));
            tool.put("riskLevel", rs.getString("risk_level"));
            tool.put("enabled", rs.getBoolean("enabled"));
            tool.put("registered", rs.getBoolean("registered"));
            tool.put("updateTime", rs.getTimestamp("update_time"));
            return tool;
        });
    }

    // 写入明确的目标状态，避免网络重试导致开关被再次翻转。
    public boolean setEnabled(long id, boolean enabled) {
        int changed = db.update("UPDATE mcp_tool SET enabled=? WHERE id=? AND registered=1 AND enabled<>?", enabled, id, enabled);
        return changed == 1 || db.queryForObject("SELECT COUNT(*) FROM mcp_tool WHERE id=? AND registered=1 AND enabled=?",
                Integer.class, id, enabled) == 1;
    }
}
