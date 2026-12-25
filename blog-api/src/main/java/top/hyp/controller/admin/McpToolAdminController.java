package top.hyp.controller.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.hyp.mcp.McpToolService;
import top.hyp.model.vo.Result;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/mcp/tools")
public class McpToolAdminController {
    private final McpToolService tools;

    @GetMapping
    public Result list() {
        return Result.ok("查询成功", tools.list());
    }

    /** 仅接受布尔值，缺失或错误的参数不能被自动转换成禁用操作。 */
    @PutMapping("/{id}/status")
    public Result status(@PathVariable long id, @RequestBody java.util.Map<String, Object> body) {
        Object enabled = body.get("enabled");
        if (!(enabled instanceof Boolean)) return Result.create(400, "请指定工具状态");
        if (!tools.setEnabled(id, (Boolean) enabled)) return Result.create(404, "工具不存在");
        return Result.ok((Boolean) enabled ? "工具已启用" : "工具已禁用");
    }
}
