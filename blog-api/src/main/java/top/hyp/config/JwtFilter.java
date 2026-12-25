package top.hyp.config;

import io.jsonwebtoken.Claims;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.GenericFilterBean;
import top.hyp.model.vo.Result;
import top.hyp.mcp.McpAuthorizationService;
import top.hyp.mcp.McpBridge;
import top.hyp.util.JacksonUtils;
import top.hyp.util.JwtUtils;

import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.List;
import java.util.Map;
import java.util.Collection;

/**
 * @Description: JWT请求过滤器
 * @Author: Naccl
 * @Date: 2020-07-21
 */
public class JwtFilter extends GenericFilterBean {
	private final McpBridge bridge;
	private final McpAuthorizationService grants;

	public JwtFilter(McpBridge bridge, McpAuthorizationService grants) {
		this.bridge = bridge;
		this.grants = grants;
	}

	// 只允许现有 MCP 工具实际使用的接口，禁止用 MCP 凭证调用其他后台操作。
	private boolean allowed(HttpServletRequest request, Collection<?> scopes, Collection<?> enabled) {
		// 按实际入口工具检查开关。创建草稿需要内部查询分类，不能被独立的分类查询开关误伤。
		String tool = request.getHeader("X-MCP-Tool");
		if (tool == null || !enabled.contains(tool)) return false;
		switch (request.getMethod() + " " + request.getServletPath()) {
			case "GET /admin/categoryAndTag":
				return tool.equals("list_taxonomy") && !scopes.isEmpty()
						|| tool.equals("create_draft") && scopes.contains("draft:write")
						|| tool.equals("update_draft") && scopes.contains("draft:write") && scopes.contains("draft:read");
			case "GET /admin/blogs": return tool.equals("list_posts") && scopes.contains("blog:read");
			case "GET /admin/blog": return tool.equals("get_article") && scopes.contains("blog:read");
			case "GET /admin/drafts": return tool.equals("list_posts") && scopes.contains("draft:read");
			case "POST /admin/draft/snapshot":
				return scopes.contains("draft:read") && (tool.equals("get_draft")
						|| tool.equals("update_draft") && scopes.contains("draft:write")
						|| tool.equals("publish_draft") && scopes.contains("blog:publish"));
			case "POST /admin/draft": return tool.equals("create_draft") && scopes.contains("draft:write");
			case "PUT /admin/draft":
				return tool.equals("update_draft") && scopes.contains("draft:read") && scopes.contains("draft:write")
						&& request.getParameter("version") != null;
			case "POST /admin/draft/publish":
				return tool.equals("publish_draft") && scopes.contains("draft:read") && scopes.contains("blog:publish");
			default: return false;
		}
	}

	@Override
	public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain) throws IOException, ServletException {
		HttpServletRequest request = (HttpServletRequest) servletRequest;
		HttpServletResponse response = (HttpServletResponse) servletResponse;
		//后台管理路径外的请求直接跳过
		if (!request.getRequestURI().startsWith(request.getContextPath() + "/admin")) {
			filterChain.doFilter(request, servletResponse);
			return;
		}
		String jwt = request.getHeader("Authorization");
		String access = request.getHeader("X-MCP-Token");
		// MCP 请求必须来自可信服务，且不能同时携带 CMS 的 JWT，防止两种身份混用。
		if (access != null) {
			if (jwt != null || !bridge.trusted(request)) {
				response.setStatus(403);
				return;
			}
			try {
				// 工具发现与实际执行之间可能发生撤销，执行业务前重新检查令牌、路径和权限。
				Map<String, Object> grant = grants.verify(access);
				// 即使客户端缓存了旧工具列表，只有当前授权明确允许直接发布才可写入。
				boolean blockedPublish = "/admin/draft/publish".equals(request.getServletPath())
						&& !"DIRECT".equals(grant.get("publishPolicy"));
				if (blockedPublish || !allowed(request, (Collection<?>) grant.get("scopes"), (Collection<?>) grant.get("enabledTools"))) {
					response.setStatus(403);
					return;
				}
				// 通过上述检查后，仅为当前请求建立管理员身份，无需签发新的博客 JWT。
				SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
						grant.get("username"), null, AuthorityUtils.createAuthorityList("ROLE_admin")));
			} catch (McpAuthorizationService.Denied ex) {
				response.setStatus(401);
				return;
			}
		}
		if (JwtUtils.judgeTokenIsExist(jwt)) {
			try {
				Claims claims = JwtUtils.getTokenBody(jwt);
				String username = claims.getSubject();
				List<GrantedAuthority> authorities = AuthorityUtils.commaSeparatedStringToAuthorityList((String) claims.get("authorities"));
				UsernamePasswordAuthenticationToken token = new UsernamePasswordAuthenticationToken(username, null, authorities);
				SecurityContextHolder.getContext().setAuthentication(token);
			} catch (Exception e) {
				e.printStackTrace();
				response.setContentType("application/json;charset=utf-8");
				Result result = Result.create(403, "凭证已失效，请重新登录！");
				PrintWriter out = response.getWriter();
				out.write(JacksonUtils.writeValueAsString(result));
				out.flush();
				out.close();
				return;
			}
		}
		filterChain.doFilter(servletRequest, servletResponse);
	}
}
