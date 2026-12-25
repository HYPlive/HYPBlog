package top.hyp.mcp;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.*;

@Service
@RequiredArgsConstructor
public class McpLogService {
    private final JdbcTemplate db;

    // 仅接受约定的结果码，由 Java 生成固定摘要，禁止将原始异常、正文或凭据写入日志。
    public enum Outcome {
        OK("SUCCESS", "调用成功"),
        DISABLED("DENIED", "工具已禁用或未登记"),
        SCOPE("DENIED", "授权权限不足"),
        FORBIDDEN("DENIED", "后台拒绝访问"),
        INVALID_INPUT("FAILED", "参数校验失败"),
        CANCELLED("DENIED", "未确认发布"),
        APPROVAL_REQUIRED("UNKNOWN", "等待浏览器批准，尚未发布"),
        MANUAL_REVIEW("DENIED", "需管理员在草稿箱审核发布"),
        VERSION("CONFLICT", "草稿版本已变化或已发布"),
        UNCONFIRMED("UNKNOWN", "无法确认执行结果，请先核对再重试"),
        ERROR("FAILED", "工具执行失败");

        final String result, summary;
        Outcome(String result, String summary) {
            this.result = result;
            this.summary = summary;
        }
    }

    public static class Event {
        public String grantId, tool;
        public Long targetId;
        public Integer duration;
        public Outcome outcome;
    }

    /** 从已验证的授权关联客户端和用户。调用过程中即使发生撤销，仍应保留本次记录。 */
    public boolean append(Event e) {
        if (e.outcome == null || e.duration == null || e.duration < 0 || e.grantId == null
                || e.tool == null || (e.targetId != null && e.targetId <= 0)) return false;
        return db.update("INSERT INTO mcp_operation_log(request_id,authorization_id,client_id,user_id,"
                + "tool_name,target_id,operation_summary,result,error_code,duration) "
                + "SELECT ?,a.id,a.client_id,a.user_id,COALESCE(t.tool_name,'unknown'),?,?,?,?,? "
                + "FROM mcp_authorization a LEFT JOIN mcp_tool t ON t.tool_name=? "
                + "WHERE a.grant_id=? AND a.resource=?", UUID.randomUUID().toString(), e.targetId,
                e.outcome.summary, e.outcome.result, e.outcome == Outcome.OK ? null : e.outcome.name(),
                e.duration, e.tool, e.grantId, bridge.resource) == 1;
    }

    private final McpBridge bridge;
    private static final String FROM = " FROM mcp_operation_log l LEFT JOIN mcp_client c ON c.client_id=l.client_id ";
    // 明确列出展示字段，客户端被清理后仍可按历史标识查询。
    private static final String SELECT = "SELECT l.id,l.request_id AS requestId,l.authorization_id AS authorizationId,"
            + "l.client_id AS clientId,c.client_name AS clientName,l.user_id AS userId,l.tool_name AS toolName,"
            + "l.target_id AS targetId,l.operation_summary AS summary,l.result,l.error_code AS errorCode,"
            + "l.duration,l.create_time AS createTime";

    public Map<String,Object> list(String client, String tool, String result, Long start, Long end,
                                   int pageNum, int pageSize) {
        String where = FROM + "WHERE 1=1";
        List<Object> args = new ArrayList<>();
        if (!client.isEmpty()) {
            where += " AND (LOCATE(?,c.client_name)>0 OR l.client_id=?)";
            args.add(client);
            args.add(client);
        }
        if (!tool.isEmpty()) {
            where += " AND l.tool_name=?";
            args.add(tool);
        }
        if (!result.isEmpty()) {
            where += " AND l.result=?";
            args.add(result);
        }
        // 前端提交毫秒时间戳，时间范围采用左闭右开，避免遗漏最后一秒的毫秒记录。
        if (start != null) {
            where += " AND l.create_time>=?";
            args.add(new Timestamp(start));
        }
        if (end != null) {
            where += " AND l.create_time<?";
            args.add(new Timestamp(end));
        }
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("total", db.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray()));
        args.add(pageSize);
        args.add((pageNum - 1L) * pageSize);
        data.put("list", db.queryForList(SELECT + where + " ORDER BY l.create_time DESC,l.id DESC LIMIT ? OFFSET ?", args.toArray()));
        return data;
    }
}
