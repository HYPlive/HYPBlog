package top.hyp.mcp;

import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import top.hyp.mcp.McpAuthorizationService.Request;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;

// 与普通管理接口分开，避免通用日志切面记录授权请求参数。
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/mcp")
public class McpInternalController {
    private final McpBridge bridge;
    private final McpAuthorizationService service;

    private final McpLogService logs;
    private final McpToolService tools;

    public static class Catalog {
        public java.util.List<McpToolService.Definition> tools;
    }

    // 只接受同机 MCP 服务的完整清单，OAuth 令牌和 CMS 登录凭据均不能调用。
    @PostMapping("/tools/sync")
    public ResponseEntity<?> sync(@RequestBody Catalog catalog, HttpServletRequest request) throws IOException {
        if (!bridge.trusted(request)) return ResponseEntity.status(403).build();
        try {
            tools.sync(catalog.tools);
            return ResponseEntity.ok(Collections.singletonMap("count", catalog.tools.size()));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().build();
        }
    }

    // 复用同机桥接密钥，禁止浏览器或普通 OAuth 客户端伪造日志。
    @PostMapping("/audit")
    public ResponseEntity<?> audit(@RequestBody McpLogService.Event event, HttpServletRequest request) throws IOException {
        if (!bridge.trusted(request)) return ResponseEntity.status(403).build();
        if (!logs.append(event)) return ResponseEntity.badRequest().build();
        return ResponseEntity.noContent().build();
    }

    /** 403 表示内部调用方未通过验证，401 表示客户端或授权凭据无效，由 Node 转成相应 OAuth 错误。 */
    @PostMapping("/{action}")
    public ResponseEntity<?> execute(@PathVariable String action, @RequestBody Request input,
                                     HttpServletRequest request) throws IOException {
        if (!bridge.trusted(request)) return ResponseEntity.status(403).build();
        try {
            switch (action) {
                case "register":
                    service.register(input);
                    return ResponseEntity.ok(Collections.emptyMap());
                case "client": return ResponseEntity.ok(service.client(input.clientId));
                case "grant": return ResponseEntity.ok(service.grant(input));
                case "refresh": return ResponseEntity.ok(service.refresh(input));
                case "revoke": return ResponseEntity.ok(service.revoke(input));
                case "verify": return ResponseEntity.ok(service.verify(input.token));
                default: return ResponseEntity.notFound().build();
            }
        } catch (McpAuthorizationService.Denied | JwtException | IllegalArgumentException | EmptyResultDataAccessException ex) {
            return ResponseEntity.status(401).build();
        }
    }
}
