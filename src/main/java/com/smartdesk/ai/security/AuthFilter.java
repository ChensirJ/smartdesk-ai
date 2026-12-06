package com.smartdesk.ai.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.config.AiProperties;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Optional;

/**
 * 轻量级 JWT 鉴权过滤器：
 * - 解析 Authorization: Bearer <token> 写入 AuthContext
 * - 支持 strict=true 强制拦截未登录请求，或默认兼容本地访客体验模式（写/管理操作仍强制 RBAC）
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class AuthFilter implements Filter {

    private final JwtTokenUtil jwtTokenUtil;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse resp = (HttpServletResponse) response;
        String path = req.getRequestURI();

        try {
            String authHeader = req.getHeader("Authorization");
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                String token = authHeader.substring(7).trim();
                Optional<AuthUser> user = jwtTokenUtil.parseToken(token);
                if (user.isPresent()) {
                    AuthContext.set(user.get());
                } else if (aiProperties.getAuth().isStrict() && isProtectedApi(path)) {
                    writeUnauthorized(resp, "登录态已失效，请重新登录");
                    return;
                }
            } else if (aiProperties.getAuth().isStrict() && isProtectedApi(path)) {
                writeUnauthorized(resp, "请先登录获取访问令牌");
                return;
            }
            chain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private boolean isProtectedApi(String path) {
        return path.startsWith("/api/") && !path.startsWith("/api/auth/");
    }

    private void writeUnauthorized(HttpServletResponse resp, String msg) throws IOException {
        resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding("UTF-8");
        resp.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(401, msg)));
    }
}
