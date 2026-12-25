package top.hyp.controller.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.hyp.mcp.McpGrantAdminService;
import top.hyp.model.vo.Result;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/mcp/authorizations")
public class McpGrantAdminController {
    private final McpGrantAdminService service;

    public static class Change {
        public Long version;
        public String remark;
        public String publishPolicy;
        public List<String> scopes;
    }

    @GetMapping
    public Result list(@RequestParam(defaultValue = "") String keyword,
                       @RequestParam(defaultValue = "") String status,
                       @RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "10") int pageSize) {
        return Result.ok("查询成功", service.list(keyword, status, pageNum, pageSize));
    }

    @GetMapping("/{id}")
    public Result detail(@PathVariable long id) {
        return Result.ok("查询成功", service.detail(id));
    }

    @PutMapping("/{id}/remark")
    public Result remark(@PathVariable long id, @RequestBody Change change) {
        service.remark(id, change.version, change.remark);
        return Result.ok("备注已保存");
    }

    @PutMapping("/{id}/scopes")
    public Result scopes(@PathVariable long id, @RequestBody Change change) {
        service.scopes(id, change.version, change.scopes);
        return Result.ok("权限已更新");
    }

    @PutMapping("/{id}/publish-policy")
    public Result publishPolicy(@PathVariable long id, @RequestBody Change change) {
        service.publishPolicy(id, change.version, change.publishPolicy);
        return Result.ok("发布策略已更新");
    }

    @PostMapping("/{id}/revoke")
    public Result revoke(@PathVariable long id, @RequestBody Change change) {
        service.revoke(id, change.version);
        return Result.ok("授权已撤销");
    }

    @ExceptionHandler(McpGrantAdminService.GrantError.class)
    public Result grantError(McpGrantAdminService.GrantError error) {
        return Result.create(error.code, error.getMessage());
    }
}
