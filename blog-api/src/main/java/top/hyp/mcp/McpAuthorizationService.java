package top.hyp.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hyp.util.JwtUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

/**
 * 管理 OAuth 客户端注册、用户授权和令牌。一份授权可先后签发多对令牌。
 * 主键 id 供数据库关联令牌，grantId 供 Node 定位该授权下的会话。
 */
@Service
@RequiredArgsConstructor
public class McpAuthorizationService {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final McpBridge bridge;
    private final McpToolService tools;
    private static final SecureRandom RANDOM = new SecureRandom();
    static final Set<String> SCOPES = new HashSet<>(Arrays.asList(
            "blog:read", "draft:read", "draft:write", "blog:publish"));

    /** 各内部接口按需读取字段。token 和 jwt 可能含凭据，禁止记录完整请求。 */
    public static class Request {
        public String clientId, name, secretHash, method, token, jwt;
        public List<String> redirects, scopes;
    }

    public static class Denied extends RuntimeException {}

    private static void require(boolean condition) {
        if (!condition) throw new Denied();
    }

    private String encode(List<String> values) {
        try {
            return json.writeValueAsString(values);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private List<String> decode(String data) {
        try {
            return Arrays.asList(json.readValue(data, String[].class));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    // 32 字节随机数经无填充 Base64URL 编码后为 43 个字符。签发与查询均对该文本计算摘要。
    private static byte[] digest(String token) {
        require(token != null && token.matches("[A-Za-z0-9_-]{43}"));
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 保存 Node 已校验的回调地址和客户端信息。注册有效期为 30 天，此时尚未授予博客权限。 */
    public void register(Request r) {
        require(r.clientId != null && UUID.fromString(r.clientId).toString().equals(r.clientId));
        require(r.redirects != null && !r.redirects.isEmpty() && r.redirects.size() <= 10);
        require(("none".equals(r.method) && r.secretHash == null) ||
                ("client_secret_post".equals(r.method) && r.secretHash != null && r.secretHash.matches("[a-f0-9]{64}")));
        require(db.queryForObject("SELECT COUNT(*) FROM mcp_client WHERE status='ACTIVE' AND expire_time>NOW()", Integer.class) < 1000);
        db.update("INSERT INTO mcp_client(client_id,client_name,client_secret_hash,client_secret_expire_time,"
                + "redirect_uris,auth_method,expire_time) VALUES(?,?,?,IF(?='none',NULL,NOW()+INTERVAL 30 DAY),?,?,NOW()+INTERVAL 30 DAY)",
                r.clientId, r.name, r.secretHash, r.method, encode(r.redirects), r.method);
    }

    /** 供 SDK 恢复有效客户端的元数据，机密客户端还需由 Node 核对派生密钥的摘要。 */
    public Map<String,Object> client(String clientId) {
        List<Map<String,Object>> rows = db.query("SELECT *,UNIX_TIMESTAMP(create_time) issued,"
                + "UNIX_TIMESTAMP(client_secret_expire_time) secret_exp FROM mcp_client WHERE client_id=? "
                + "AND status='ACTIVE' AND expire_time>NOW() AND (client_secret_expire_time IS NULL OR client_secret_expire_time>NOW())",
                (rs, n) -> {
                    Map<String,Object> result = new HashMap<>();
                    result.put("client_id", rs.getString("client_id"));
                    result.put("client_name", rs.getString("client_name"));
                    result.put("client_id_issued_at", rs.getLong("issued"));
                    result.put("redirect_uris", decode(rs.getString("redirect_uris")));
                    result.put("token_endpoint_auth_method", rs.getString("auth_method"));
                    if (rs.getString("client_secret_hash") != null) {
                        result.put("secretHash", rs.getString("client_secret_hash"));
                        result.put("client_secret_expires_at", rs.getLong("secret_exp"));
                    }
                    return result;
                }, clientId);
        require(rows.size() == 1);
        return rows.get(0);
    }

    // 发布前必须先读取草稿快照，因此发布权限依赖草稿读取权限。
    void checkScopes(List<String> scopes) {
        require(scopes != null && !scopes.isEmpty() && SCOPES.containsAll(scopes));
        require(!scopes.contains("blog:publish") || scopes.contains("draft:read"));
    }

    /** Node 完成授权码与 PKCE 校验后，在同一事务中创建独立授权并签发首对令牌。 */
    @Transactional
    public Map<String,Object> grant(Request r) {
        client(r.clientId);
        checkScopes(r.scopes);
        // 只在授权码兑换时验证博客登录凭据，后续不保存或重新签发管理员 JWT。
        Claims claims = JwtUtils.getTokenBody(r.jwt);
        require(Arrays.asList(claims.get("authorities", String.class).split(",")).contains("ROLE_admin"));
        // 授权最晚在首次登录 JWT 到期时失效，且最长七天。刷新沿用这个截止时间。
        long expiry = Math.min(claims.getExpiration().getTime() / 1000, now() + 7 * 86400);
        String grant = UUID.randomUUID().toString();
        String scopes = encode(r.scopes);
        // 写入时复核当前角色，避免给登录后已失去管理员权限的用户建立授权。
        require(db.update("INSERT INTO mcp_authorization(grant_id,client_id,user_id,resource,original_scopes,scopes,expire_time) "
                + "SELECT ?,?,id,?,?,?,FROM_UNIXTIME(?) FROM `user` WHERE username=? AND BINARY role='ROLE_admin'",
                grant, r.clientId, bridge.resource, scopes, scopes, expiry, claims.getSubject()) == 1);
        Long id = db.queryForObject("SELECT id FROM mcp_authorization WHERE grant_id=?", Long.class, grant);
        return issue(id, grant, expiry, r.scopes);
    }

    /** 原文只随签发响应返回，数据库仅保存二进制摘要。 */
    private String newToken(long id, String type, long expires) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("INSERT INTO mcp_token(authorization_id,token_hash,token_type,expire_time) VALUES(?,?,?,FROM_UNIXTIME(?))",
                id, digest(token), type, expires);
        return token;
    }

    /** 首次签发和刷新共用此方法。访问令牌最长 15 分钟，两种令牌均受授权截止时间约束。 */
    private Map<String,Object> issue(long id, String grant, long expiry, List<String> scopes) {
        long start = now();
        long end = Math.min(start + 900, expiry);
        require(end > start);
        Map<String,Object> result = new HashMap<>();
        result.put("grantId", grant);
        result.put("access_token", newToken(id, "ACCESS", end));
        result.put("refresh_token", newToken(id, "REFRESH", expiry));
        result.put("token_type", "Bearer");
        result.put("expires_in", end - start);
        result.put("scope", String.join(" ", scopes));
        return result;
    }

    private static final String ACTIVE = " FROM mcp_authorization a JOIN mcp_client c ON c.client_id=a.client_id "
            + "JOIN `user` u ON u.id=a.user_id WHERE BINARY u.role='ROLE_admin' AND a.resource=? "
            + "AND a.status='ACTIVE' AND c.status='ACTIVE' AND a.expire_time>NOW() AND c.expire_time>NOW() ";

    /** 复核资源地址和当前用户角色。令牌、授权和客户端注册中最早的到期时间决定会话上限。 */
    public Map<String,Object> verify(String token) {
        List<Map<String,Object>> rows = db.query("SELECT a.id,a.grant_id,a.client_id,a.scopes,a.publish_policy,u.username,"
                + "UNIX_TIMESTAMP(LEAST(t.expire_time,a.expire_time,c.expire_time)) expires "
                + "FROM mcp_token t JOIN mcp_authorization a ON a.id=t.authorization_id "
                + "JOIN mcp_client c ON c.client_id=a.client_id JOIN `user` u ON u.id=a.user_id "
                + "WHERE t.token_hash=? AND t.token_type='ACCESS' AND t.status='ACTIVE' AND BINARY u.role='ROLE_admin' "
                + "AND a.resource=? AND a.status='ACTIVE' AND c.status='ACTIVE' "
                + "AND LEAST(t.expire_time,a.expire_time,c.expire_time)>NOW()", (rs, n) -> {
            Map<String,Object> result = new HashMap<>();
            result.put("id", rs.getLong("id"));
            result.put("grantId", rs.getString("grant_id"));
            result.put("clientId", rs.getString("client_id"));
            result.put("username", rs.getString("username"));
            result.put("publishPolicy", rs.getString("publish_policy"));
            result.put("expiresAt", rs.getLong("expires"));
            List<String> scopes = decode(rs.getString("scopes"));
            checkScopes(scopes);
            result.put("scopes", scopes);
            return result;
        }, digest(token), bridge.resource);
        require(rows.size() == 1);
        Map<String,Object> data = rows.get(0);
        // 禁止发布时在工具发现阶段隐藏入口。审批策略允许查看待发布版本，写入仍由 Java 拦截。
        List<String> enabled = tools.enabledNames();
        if ("DISABLED".equals(data.get("publishPolicy"))) enabled.remove("publish_draft");
        data.put("enabledTools", enabled);
        // 同一工具可能多次调用 Java，每份授权至多每分钟更新一次最近使用时间。
        db.update("UPDATE mcp_authorization SET last_used_time=NOW(3) WHERE id=? "
                + "AND (last_used_time IS NULL OR last_used_time<NOW()-INTERVAL 1 MINUTE)", data.remove("id"));
        return data;
    }

    // 轮换和撤销都先锁同一授权记录，避免并发请求各自签发一组有效令牌。
    private Map<String,Object> lock(Request r) {
        List<Map<String,Object>> rows = db.queryForList("SELECT a.id,a.grant_id,CAST(a.scopes AS CHAR) scopes,UNIX_TIMESTAMP(a.expire_time) expires"
                + ACTIVE + "AND a.client_id=? AND a.id=(SELECT authorization_id FROM mcp_token WHERE token_hash=?) FOR UPDATE",
                bridge.resource, r.clientId, digest(r.token));
        require(rows.size() == 1);
        return rows.get(0);
    }

    /** 持锁后撤销整份授权，使现有访问令牌和刷新令牌同时失效。 */
    void revoke(long id, String reason) {
        db.update("UPDATE mcp_authorization SET status='REVOKED',revoke_time=NOW(3),revoke_reason=?,version=version+1 WHERE id=?", reason, id);
        db.update("UPDATE mcp_token SET status='REVOKED' WHERE authorization_id=? AND status='ACTIVE'", id);
    }

    /** 根据客户端和令牌定位授权，返回 grantId 供 Node 关闭对应会话，不影响其他独立授权。 */
    @Transactional
    public Map<String,Object> revoke(Request r) {
        Map<String,Object> grant = lock(r);
        revoke(((Number) grant.get("id")).longValue(), "CLIENT_REVOKE");
        return Collections.singletonMap("grantId", grant.get("grant_id"));
    }

    /**
     * 客户端主动提交刷新令牌时才执行轮换。先锁授权，再锁刷新令牌，保证并发请求按顺序处理。
     * 成功时旧访问令牌失效，旧刷新令牌标记为 USED。再次提交 USED 令牌会撤销整份授权。
     * 返回值为新令牌对，或包含 revoked 字段的撤销结果。
     */
    @Transactional
    public Map<String,Object> refresh(Request r) {
        Map<String,Object> grant = lock(r);
        long id = ((Number) grant.get("id")).longValue();
        String uuid = (String) grant.get("grant_id");
        List<String> current = decode((String) grant.get("scopes"));
        // 未指定 scope 时继承当前权限。显式申请的范围只能缩小，不能恢复此前已移除的权限。
        List<String> scopes = r.scopes == null ? current : r.scopes;
        Map<String,Object> old = db.queryForMap("SELECT id,status FROM mcp_token WHERE token_hash=? AND authorization_id=? "
                + "AND token_type='REFRESH' AND expire_time>NOW() FOR UPDATE", digest(r.token), id);
        if ("USED".equals(old.get("status"))) {
            // 返回正常结果以提交撤销事务，由 Node 在事务提交后返回 invalid_grant。
            revoke(id, "REFRESH_REPLAY");
            return Collections.singletonMap("revoked", uuid);
        }
        require("ACTIVE".equals(old.get("status")));
        checkScopes(scopes);
        require(current.containsAll(scopes));
        db.update("UPDATE mcp_token SET status='REVOKED' WHERE authorization_id=? AND token_type='ACCESS' AND status='ACTIVE'", id);
        // 刷新令牌时客户端可主动缩减 Scope。失去发布权限后同时清除直接发布策略。
        db.update("UPDATE mcp_authorization SET scopes=?,publish_policy=IF(?,publish_policy,'DISABLED'),"
                + "version=version+1 WHERE id=?", encode(scopes), scopes.contains("blog:publish"), id);
        Map<String,Object> pair = issue(id, uuid, ((Number) grant.get("expires")).longValue(), scopes);
        // 保留旧刷新令牌与后继令牌的关联，以便重启后仍能识别重复使用。
        Long next = db.queryForObject("SELECT id FROM mcp_token WHERE token_hash=?", Long.class,
                digest((String) pair.get("refresh_token")));
        db.update("UPDATE mcp_token SET status='USED',used_time=NOW(3),replaced_by=? WHERE id=?", next, old.get("id"));
        return pair;
    }
}
