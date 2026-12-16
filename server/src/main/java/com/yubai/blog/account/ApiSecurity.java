package com.yubai.blog.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;
import java.util.Set;

@Configuration
class ApiSecurity implements WebMvcConfigurer, HandlerInterceptor {
    private final ObjectProvider<AccountService> accounts;

    ApiSecurity(ObjectProvider<AccountService> accounts) {
        this.accounts = accounts;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        var access = method.getMethodAnnotation(Access.class);
        if (access != null && access.anonymous()) return true;
        response.setHeader("Cache-Control", "no-store");
        var session = request.getSession(false);
        var service = accounts.getIfAvailable();
        if (session == null || service == null || !(session.getAttribute("accountId") instanceof Long id)) {
            response.setStatus(401);
            return false;
        }
        var current = service.activeAccount(id);
        if (current.isEmpty() || !Long.valueOf(current.get().sessionVersion()).equals(session.getAttribute("version"))) {
            session.invalidate();
            response.setStatus(401);
            return false;
        }
        var account = current.get();
        boolean write = !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
        if (access == null || !Arrays.asList(access.roles()).contains(account.role())
                || (write && !"1".equals(request.getHeader("X-Blog-Request")))) {
            response.setStatus(403);
            return false;
        }
        request.setAttribute("currentAccount", account);
        return true;
    }
}
