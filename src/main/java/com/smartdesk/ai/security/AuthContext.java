package com.smartdesk.ai.security;

/**
 * 基于 ThreadLocal 的当前请求用户上下文
 */
public final class AuthContext {

    private static final ThreadLocal<AuthUser> HOLDER = new ThreadLocal<>();

    public static final AuthUser GUEST = AuthUser.builder()
            .username("demo-user")
            .displayName("访客体验账号")
            .role("USER")
            .department("ALL")
            .build();

    private AuthContext() {
    }

    public static void set(AuthUser user) {
        HOLDER.set(user);
    }

    public static AuthUser get() {
        AuthUser u = HOLDER.get();
        return u != null ? u : GUEST;
    }

    public static String username() {
        return get().getUsername();
    }

    public static String department() {
        return get().getDepartment();
    }

    public static boolean isAdmin() {
        return get().isAdmin();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
