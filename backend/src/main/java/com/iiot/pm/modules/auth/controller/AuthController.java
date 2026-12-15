package com.iiot.pm.modules.auth.controller;

import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.auth.entity.OperationLog;
import com.iiot.pm.modules.auth.security.LoginUser;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import com.iiot.pm.modules.auth.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final AuditLogService auditLogService;

    @GetMapping("/auth/login-config")
    public Result<Map<String, Object>> loginConfig() {
        return Result.ok(authService.getLoginConfig());
    }

    @PostMapping("/auth/login")
    public Result<Map<String, Object>> login(@Valid @RequestBody LoginRequest request) {
        return Result.ok(authService.login(request.getUsername(), request.getPassword()));
    }

    @GetMapping("/auth/me")
    public Result<LoginUser> me() {
        return Result.ok(SecurityUtils.getCurrentUser());
    }

    @GetMapping("/users")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER','SUPERVISOR')")
    public Result<List<Map<String, Object>>> listUsers(@RequestParam(required = false) String roleCode) {
        return Result.ok(authService.listUsers(roleCode));
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasAnyRole('ADMIN','SUPERVISOR')")
    public Result<PageResult<OperationLog>> auditLogs(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) String username) {
        return Result.ok(auditLogService.pageLogs(page, size, module, username));
    }

    @Data
    public static class LoginRequest {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }
}
