package top.hyp.mcp;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;

/** 仅同机 Node 进程可使用的服务凭证，独立于用户 JWT 和 OAuth 令牌。 */
@Component
public class McpBridge {
    private final byte[] key;
    final String resource;

    public McpBridge(Environment environment, @Value("${MCP_INTERNAL_KEY:}") String secret,
                     @Value("${MCP_PUBLIC_ORIGIN:http://127.0.0.1:3100}") String origin) throws IOException {
        // 显式配置优先。只有本地开发环境才读取与 Node 共用的开发密钥文件。
        if (secret.isEmpty() && environment.acceptsProfiles(Profiles.of("dev & !prod"))) {
            Path file = Paths.get(System.getProperty("user.home"), ".hypblog", "mcp-dev.key");
            if (Files.isRegularFile(file)) {
                secret = new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
            }
        }
        if (!secret.isEmpty() && secret.length() < 32) {
            throw new IllegalStateException("MCP_INTERNAL_KEY 至少需要 32 个字符");
        }
        key = secret.getBytes(StandardCharsets.UTF_8);
        resource = origin + "/mcp";
    }

    /** 同时校验直连来源和服务密钥。通过后仍需按操作检查用户授权。 */
    public boolean trusted(HttpServletRequest request) throws IOException {
        String supplied = request.getHeader("X-MCP-Key");
        return key.length > 0 && supplied != null
                && MessageDigest.isEqual(key, supplied.getBytes(StandardCharsets.UTF_8))
                && InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
    }
}
