package top.hyp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import top.hyp.config.MyAuthenticationEntryPoint;
import top.hyp.config.SecurityConfig;
import top.hyp.controller.admin.BlogAdminController;
import top.hyp.mcp.*;
import top.hyp.service.*;
import top.hyp.service.impl.UserServiceImpl;
import top.hyp.util.JwtUtils;

import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// 显式开启，创建独立的回环 MySQL 测试库，不在本地博客中创建测试账号或授权。
@EnabledIfEnvironmentVariable(named = "HYPBLOG_MCP_IT", matches = "1")
class McpPersistenceIT {
    @org.springframework.boot.test.context.TestConfiguration
    @EnableAutoConfiguration
    @Import({SecurityConfig.class, MyAuthenticationEntryPoint.class, JwtUtils.class, McpBridge.class,
            DraftWorkflow.class, top.hyp.service.impl.BlogDraftServiceImpl.class,
            PublishSettingsService.class, top.hyp.controller.admin.PublishSettingsAdminController.class,
            McpOverviewService.class, top.hyp.controller.admin.McpOverviewAdminController.class,
            top.hyp.controller.admin.BlogDraftAdminController.class,
            McpAuthorizationService.class, McpInternalController.class, BlogAdminController.class, UserServiceImpl.class,
            McpGrantAdminService.class, top.hyp.controller.admin.McpGrantAdminController.class,
            McpLogService.class, top.hyp.controller.admin.McpLogAdminController.class,
            McpToolService.class, top.hyp.controller.admin.McpToolAdminController.class})
    static class App {
        @Bean LoginLogService loginLog() { return mock(LoginLogService.class); }
        @Bean CategoryService categories() {
            CategoryService service = mock(CategoryService.class);
            top.hyp.entity.Category category = new top.hyp.entity.Category();
            category.setId(1L);
            category.setName("未分类");
            when(service.getCategoryByName("未分类")).thenReturn(category);
            when(service.getCategoryById(1L)).thenReturn(category);
            when(service.getCategoryList()).thenReturn(Collections.singletonList(category));
            return service;
        }
        @Bean TagService tags() { return mock(TagService.class); }
        @Bean BlogService blogs(top.hyp.mapper.BlogMapper mapper) {
            // 走真实文章更新 SQL，隔离本机 Redis 缓存。
            BlogService service = mock(BlogService.class);
            doAnswer(call -> {
                top.hyp.model.dto.Blog blog = call.getArgument(0);
                blog.setStatus("FINISHED");
                assertEquals(1, mapper.saveBlog(blog));
                return null;
            }).when(service).saveBlog(any());
            doAnswer(call -> {
                top.hyp.model.dto.Blog blog = call.getArgument(0);
                blog.setStatus("FINISHED");
                assertEquals(1, mapper.saveBlog(blog));
                return null;
            }).when(service).saveBlog(any());
            doAnswer(call -> {
                top.hyp.model.dto.Blog blog = call.getArgument(0);
                blog.setStatus("FINISHED");
                assertEquals(1, mapper.updateBlog(blog));
                return null;
            }).when(service).updateBlog(any());
            return service;
        }
        @Bean CommentService comments() { return mock(CommentService.class); }
    }

    @Test
    void survivesRestart() throws Exception {
        Properties config = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application-dev.properties")) {
            config.load(in);
        }
        String url = config.getProperty("spring.datasource.url");
        String prefix = "jdbc:mysql://127.0.0.1:3306/hypblog?";
        assertTrue(url.startsWith(prefix));
        String name = "hypblog_mcp_it_" + UUID.randomUUID().toString().replace("-", "");
        String user = config.getProperty("spring.datasource.username");
        String pass = config.getProperty("spring.datasource.password");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(url, user, pass));
        admin.execute("CREATE DATABASE " + name + " CHARACTER SET utf8mb4");
        try {
            String testUrl = url.replace("/hypblog?", "/" + name + "?");
            DriverManagerDataSource ds = new DriverManagerDataSource(testUrl, user, pass);
            JdbcTemplate db = new JdbcTemplate(ds);
            // 仅复制表结构，不读取开发库中的文章。
            for (String table : Arrays.asList("blog", "category", "blog_tag", "tag")) {
                db.execute("CREATE TABLE " + table + " LIKE hypblog." + table);
            }
            db.update("INSERT INTO category(id,category_name) VALUES(1,'未分类')");
            db.execute("CREATE TABLE user (id BIGINT PRIMARY KEY, username VARCHAR(100), password VARCHAR(100), role VARCHAR(50))");
            db.update("INSERT INTO user VALUES (1,'fixture',?,'ROLE_admin')", new BCryptPasswordEncoder().encode("fixture"));
            db.update("INSERT INTO user VALUES (2,'guest',?,'ROLE_visitor')", new BCryptPasswordEncoder().encode("fixture"));
            new ResourceDatabasePopulator(new FileSystemResource("../docs/sql/2026-12-24-mcp-management-up.sql")).execute(ds);
            new ResourceDatabasePopulator(new FileSystemResource("sql/2026-12-25-mcp-publish-policy-up.sql")).execute(ds);
            new ResourceDatabasePopulator(new FileSystemResource("sql/2026-12-25-mcp-tool-sync-up.sql")).execute(ds);
            new ResourceDatabasePopulator(new FileSystemResource("sql/2026-12-25-blog-publish-defaults-up.sql")).execute(ds);
            int port;
            try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                port = socket.getLocalPort();
            }
            String key = UUID.randomUUID().toString();
            String origin = "http://127.0.0.1:" + port;
            Map<String,Object> settings = new HashMap<>();
            settings.put("spring.datasource.url", testUrl);
            settings.put("spring.datasource.username", user);
            settings.put("spring.datasource.password", pass);
            settings.put("spring.datasource.initialization-mode", "never");
            settings.put("server.address", "127.0.0.1");
            settings.put("server.port", "0");
            settings.put("MCP_INTERNAL_KEY", key);
            settings.put("MCP_PUBLIC_ORIGIN", origin);
            settings.put("token.secretKey", UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""));
            settings.put("token.expireTime", "3600000");
            settings.put("logging.level.root", "WARN");
            try (ServletWebServerApplicationContext app = (ServletWebServerApplicationContext)
                    new SpringApplicationBuilder(App.class).initializers(ctx ->
                            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated", settings))).run()) {
                // 保持 Java 和临时库运行，由 Node 测试脚本重启 MCP 子进程并复用此前签发的凭据。
                ProcessBuilder runner = new ProcessBuilder("node", "persistence.it.js").directory(new File("../blog-mcp"));
                runner.environment().put("MCP_PORT", String.valueOf(port));
                runner.environment().put("MCP_PUBLIC_ORIGIN", origin);
                runner.environment().put("MCP_INTERNAL_KEY", key);
                runner.environment().put("HYPBLOG_ADMIN_URL", "http://127.0.0.1:" + app.getWebServer().getPort() + "/admin");
                Process process = runner.redirectErrorStream(true).start();
                try {
                    assertTrue(process.waitFor(60, TimeUnit.SECONDS));
                    try (Scanner output = new Scanner(process.getInputStream(), "UTF-8").useDelimiter("\\A")) {
                        assertEquals(0, process.exitValue(), output.hasNext() ? output.next() : "");
                    }
                } finally {
                    process.destroyForcibly();
                }
                assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM blog WHERE status='FINISHED' AND is_published=1 "
                        + "AND is_appreciation=0 AND is_recommend=1 AND is_comment_enabled=0 AND is_top=1", Integer.class).intValue());
                assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM blog WHERE status='FINISHED' AND content='edited' "
                        + "AND is_appreciation=1 AND is_top=1", Integer.class).intValue());
                assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM blog WHERE title='direct defaults' "
                        + "AND is_appreciation=1 AND is_recommend=1 AND is_comment_enabled=1 AND is_top=0", Integer.class).intValue());
                assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM blog WHERE title='direct defaults' "
                        + "AND is_appreciation=1 AND is_recommend=1 AND is_comment_enabled=1 AND is_top=0", Integer.class).intValue());
                assertEquals(4, db.queryForObject("SELECT COUNT(*) FROM mcp_authorization WHERE status='REVOKED'", Integer.class).intValue());
                assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM mcp_token WHERE status='ACTIVE'", Integer.class).intValue());
            }
        } finally {
            admin.execute("DROP DATABASE " + name);
        }
    }
}
