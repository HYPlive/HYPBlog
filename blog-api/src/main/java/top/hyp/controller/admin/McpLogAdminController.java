package top.hyp.controller.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.hyp.mcp.McpLogService;
import top.hyp.model.vo.Result;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/mcp/logs")
public class McpLogAdminController {
    private final McpLogService logs;

    // 仅管理员可查。列表包含脱敏详情，不对外提供写入或修改日志的管理接口。
    @GetMapping
    public Result list(@RequestParam(defaultValue = "") String client,
                       @RequestParam(defaultValue = "") String tool,
                       @RequestParam(defaultValue = "") String result,
                       @RequestParam(required = false) Long start,
                       @RequestParam(required = false) Long end,
                       @RequestParam(defaultValue = "1") int pageNum,
                       @RequestParam(defaultValue = "10") int pageSize) {
        if (pageNum < 1 || pageSize < 1 || pageSize > 100 || (start != null && end != null && start >= end))
            return Result.create(400, "分页或时间范围无效");
        return Result.ok("查询成功", logs.list(client.trim(), tool.trim(), result, start, end, pageNum, pageSize));
    }
}
