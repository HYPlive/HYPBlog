package top.hyp.controller.admin;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.hyp.mcp.McpOverviewService;
import top.hyp.model.vo.Result;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/mcp/overview")
public class McpOverviewAdminController {
    private final McpOverviewService overview;

    @GetMapping
    public Result get(@RequestParam(defaultValue = "7") int days) {
        if (days != 7 && days != 30) return Result.create(400, "请选择最近 7 天或 30 天");
        return Result.ok("查询成功", overview.load(days));
    }
}
