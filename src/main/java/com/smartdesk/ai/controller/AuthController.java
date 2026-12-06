package com.smartdesk.ai.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdesk.ai.common.ApiResponse;
import com.smartdesk.ai.entity.SysUser;
import com.smartdesk.ai.mapper.SysUserMapper;
import com.smartdesk.ai.security.AuthContext;
import com.smartdesk.ai.security.AuthUser;
import com.smartdesk.ai.security.JwtTokenUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "轻量级 JWT 鉴权与 RBAC 接口")
public class AuthController {

    private final SysUserMapper userMapper;
    private final JwtTokenUtil jwtTokenUtil;

    @Data
    public static class LoginRequest {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }

    @Operation(summary = "账号密码登录获取 JWT（演示账号：admin/admin123, dev/dev123, finance/finance123）")
    @PostMapping("/login")
    public ApiResponse<Map<String, Object>> login(@Valid @RequestBody LoginRequest req) {
        SysUser dbUser = userMapper.selectOne(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getUsername, req.getUsername().trim())
        );
        if (dbUser == null || !dbUser.getPasswordHash().equals(JwtTokenUtil.sha256Hex(req.getPassword()))) {
            throw new IllegalArgumentException("用户名或密码错误");
        }
        AuthUser authUser = AuthUser.builder()
                .username(dbUser.getUsername())
                .displayName(dbUser.getDisplayName())
                .role(dbUser.getRole())
                .department(dbUser.getDepartment())
                .build();
        String token = jwtTokenUtil.generateToken(authUser);
        return ApiResponse.ok(Map.of(
                "token", token,
                "user", authUser
        ));
    }

    @Operation(summary = "查询当前登录用户信息")
    @GetMapping("/me")
    public ApiResponse<AuthUser> me() {
        return ApiResponse.ok(AuthContext.get());
    }
}
