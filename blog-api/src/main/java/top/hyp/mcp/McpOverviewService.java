package top.hyp.mcp;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hyp.mapper.McpGrantMapper;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class McpOverviewService {
    private final JdbcTemplate db;
    private final McpGrantMapper grants;

    // 在同一事务中读取各项指标。以 MySQL 的自然日为准，时间列直接做范围查询以利用索引。
    @Transactional(readOnly = true)
    public Map<String, Object> load(int days) {
        LocalDate today = db.queryForObject("SELECT CURRENT_DATE", LocalDate.class);
        LocalDate start = today.minusDays(days - 1L);
        LocalDate end = today.plusDays(1);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("activeGrants", grants.countActive());
        data.put("tools", db.queryForMap("SELECT COUNT(*) AS total, COUNT(IF(enabled=1,1,NULL)) AS enabled FROM mcp_tool WHERE registered=1"));

        // 一个工具请求只统计一次。拒绝、冲突和结果未知均计入调用总量。
        Map<LocalDate, Map<String, Object>> daily = new HashMap<>();
        db.query("SELECT DATE(create_time) AS day, COUNT(*) AS calls, SUM(result='SUCCESS') AS successes,"
                + " SUM(result='SUCCESS' AND tool_name='create_draft') AS drafts,"
                + " SUM(result='SUCCESS' AND tool_name='publish_draft') AS published"
                + " FROM mcp_operation_log WHERE create_time>=? AND create_time<? GROUP BY DATE(create_time)",
                rs -> {
                    LocalDate date = rs.getObject("day", LocalDate.class);
                    daily.put(date, day(date, rs.getLong("calls"), rs.getLong("successes"),
                            rs.getLong("drafts"), rs.getLong("published")));
                }, start, end);
        List<Map<String, Object>> trend = new ArrayList<>();
        // 空白日期补零，避免图表跨天连线误导读者。
        for (LocalDate date = start; date.isBefore(end); date = date.plusDays(1)) {
            trend.add(daily.getOrDefault(date, day(date, 0, 0, 0, 0)));
        }
        data.put("trend", trend);
        data.put("toolRanking", db.queryForList("SELECT l.tool_name AS toolName, t.display_name AS displayName,"
                + " COUNT(*) AS calls FROM mcp_operation_log l LEFT JOIN mcp_tool t ON t.tool_name=l.tool_name"
                + " WHERE l.create_time>=? AND l.create_time<? GROUP BY l.tool_name,t.display_name"
                + " ORDER BY calls DESC,l.tool_name LIMIT 5", start, end));
        // 客户端名称可重复，按独立授权编号区分同名的设备和应用。
        data.put("grantRanking", db.queryForList("SELECT l.authorization_id AS grantId, c.client_name AS clientName,"
                + " COUNT(*) AS calls FROM mcp_operation_log l LEFT JOIN mcp_client c ON c.client_id=l.client_id"
                + " WHERE l.create_time>=? AND l.create_time<? AND l.authorization_id IS NOT NULL"
                + " GROUP BY l.authorization_id,c.client_name ORDER BY calls DESC,l.authorization_id LIMIT 5", start, end));
        data.put("recentIssues", db.queryForList("SELECT l.id,l.create_time AS createTime,l.tool_name AS toolName,"
                + " c.client_name AS clientName,l.authorization_id AS grantId,l.result,l.operation_summary AS summary"
                + " FROM mcp_operation_log l LEFT JOIN mcp_client c ON c.client_id=l.client_id"
                + " WHERE l.create_time>=? AND l.create_time<? AND l.result<>'SUCCESS'"
                + " ORDER BY l.create_time DESC,l.id DESC LIMIT 5", start, end));
        return data;
    }

    private Map<String, Object> day(LocalDate date, long calls, long successes, long drafts, long published) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("date", date.toString());
        item.put("calls", calls);
        item.put("successes", successes);
        item.put("drafts", drafts);
        item.put("published", published);
        return item;
    }
}
