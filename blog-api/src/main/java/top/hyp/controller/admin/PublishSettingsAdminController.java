package top.hyp.controller.admin;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import top.hyp.model.vo.Result;
import top.hyp.service.PublishSettingsService;
import top.hyp.service.PublishSettingsService.Settings;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/mcp/publish-defaults")
public class PublishSettingsAdminController {
    private final PublishSettingsService settings;

    @GetMapping
    public Result get() {
        return Result.ok("查询成功", settings.current());
    }

    @PutMapping
    public Result save(@RequestBody JsonNode body) {
        // 全量保存必须显式提交四个布尔值，拒绝缺字段或字符串被隐式转换成关闭。
        JsonNode version = body.path("version");
        if (!version.isIntegralNumber() || !version.canConvertToLong() || version.longValue() < 1
                || !body.path("appreciation").isBoolean() || !body.path("recommend").isBoolean()
                || !body.path("commentEnabled").isBoolean() || !body.path("top").isBoolean()) {
            return Result.create(400, "请提交完整的发布设置和有效版本");
        }
        Settings next = new Settings(body.get("appreciation").booleanValue(), body.get("recommend").booleanValue(),
                body.get("commentEnabled").booleanValue(), body.get("top").booleanValue(), version.longValue());
        if (!settings.save(next)) return Result.create(409, "设置已被修改，请重新加载后再保存");
        return Result.ok("默认发布设置已保存", settings.current());
    }
}
