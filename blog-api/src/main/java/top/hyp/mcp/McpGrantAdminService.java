package top.hyp.mcp;

import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.hyp.mapper.McpGrantMapper;
import top.hyp.model.vo.McpGrantView;
import top.hyp.util.JacksonUtils;

import java.util.*;

@Service
@RequiredArgsConstructor
public class McpGrantAdminService {
    private final McpGrantMapper mapper;
    private final McpAuthorizationService authorizations;

    public static class GrantError extends RuntimeException {
        public final int code;

        GrantError(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    public Map<String, Object> list(String keyword, String status, int pageNum, int pageSize) {
        if (pageNum < 1 || pageSize < 1 || pageSize > 100 || keyword.length() > 255
                || !Arrays.asList("", "ACTIVE", "EXPIRED", "REVOKED", "DISABLED").contains(status)) {
            throw new GrantError(400, "请检查筛选条件和分页参数");
        }
        PageHelper.startPage(pageNum, pageSize);
        PageInfo<McpGrantView> page = new PageInfo<>(mapper.list(keyword.trim(), status));
        Map<String, Object> data = new HashMap<>();
        data.put("list", page.getList());
        data.put("total", page.getTotal());
        return data;
    }

    public McpGrantView detail(long id) {
        McpGrantView row = mapper.find(id, false);
        if (row == null) throw new GrantError(404, "授权记录不存在");
        return row;
    }

    // 令牌轮换也会更新授权版本。锁定后核对页面读取的版本，防止旧页面覆盖最新授权。
    private McpGrantView lock(long id, Long version) {
        McpGrantView row = mapper.find(id, true);
        if (row == null) throw new GrantError(404, "授权记录不存在");
        if (!row.getVersion().equals(version)) throw new GrantError(409, "授权已变更，请刷新后重试");
        return row;
    }

    @Transactional
    public void remark(long id, Long version, String remark) {
        if (remark == null || remark.length() > 255) throw new GrantError(400, "备注最多 255 个字符");
        lock(id, version);
        mapper.updateRemark(id, remark.trim());
    }

    @Transactional
    public void scopes(long id, Long version, List<String> scopes) {
        McpGrantView row = lock(id, version);
        if (!"ACTIVE".equals(row.getStatus())) throw new GrantError(409, "只能调整有效授权的权限");
        if (scopes == null || scopes.isEmpty() || scopes.contains(null)
                || new HashSet<>(scopes).size() != scopes.size()) {
            throw new GrantError(400, "请至少选择一项权限，不能重复选择");
        }
        // 原始同意范围是上限。管理员可以恢复曾移除的权限，不能绕过用户同意扩大范围。
        if (!Arrays.asList(row.getOriginalScopes()).containsAll(scopes)) {
            throw new GrantError(400, "超出原始授权范围，请让客户端重新发起授权");
        }
        try {
            authorizations.checkScopes(scopes);
        } catch (McpAuthorizationService.Denied ex) {
            throw new GrantError(400, "权限无效，发布文章需同时允许读取草稿");
        }
        // 收回发布权限时同步关闭策略，后续恢复 Scope 也要重新选择直接发布。
        mapper.updateScopes(id, JacksonUtils.writeValueAsString(scopes), scopes.contains("blog:publish"));
    }

    /** 按授权记录独立管理，同一客户端的多次授权也可以采用不同策略。 */
    @Transactional
    public void publishPolicy(long id, Long version, String policy) {
        McpGrantView row = lock(id, version);
        if (!"ACTIVE".equals(row.getStatus())) throw new GrantError(409, "只能调整有效授权的发布策略");
        if (!Arrays.asList("DISABLED", "APPROVAL", "DIRECT").contains(policy)) {
            throw new GrantError(400, "发布策略无效");
        }
        if (!"DISABLED".equals(policy)
                && !Arrays.asList(row.getScopes()).containsAll(Arrays.asList("blog:publish", "draft:read"))) {
            throw new GrantError(400, "请先授予读取草稿和发布文章权限");
        }
        mapper.updatePublishPolicy(id, policy);
    }

    @Transactional
    public void revoke(long id, Long version) {
        McpGrantView row = lock(id, version);
        if ("REVOKED".equals(row.getStatus()) || "EXPIRED".equals(row.getStatus())) {
            throw new GrantError(409, "该授权已失效");
        }
        // 按授权主键撤销，保留历史记录；同一应用的其他授权仍可继续使用。
        authorizations.revoke(id, "ADMIN_REVOKE");
    }
}
