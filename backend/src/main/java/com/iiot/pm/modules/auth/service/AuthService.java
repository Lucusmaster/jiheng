package com.iiot.pm.modules.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.modules.auth.entity.SysUser;
import com.iiot.pm.modules.auth.mapper.SysUserMapper;
import com.iiot.pm.modules.auth.security.JwtTokenProvider;
import com.iiot.pm.modules.auth.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AuthService {

    public static final String DEFAULT_DEMO_PASSWORD = "IiotDemo@2026";

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final AuditLogService auditLogService;

    @Value("${iiot.security.allow-demo-init:true}")
    private boolean allowDemoInit;

    @Value("${iiot.security.demo-init-password:IiotDemo@2026}")
    private String demoInitPassword;

    public Map<String, Object> getLoginConfig() {
        boolean defaultDemoPasswordActive = allowDemoInit && DEFAULT_DEMO_PASSWORD.equals(demoInitPassword);
        return Map.of(
                "allowDemoInit", allowDemoInit,
                "defaultDemoPasswordActive", defaultDemoPasswordActive
        );
    }

    public Map<String, Object> login(String username, String password) {
        SysUser user = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (user == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            auditLogService.recordWithActor(
                    user != null ? user.getId() : null,
                    username,
                    "AUTH", "LOGIN_FAIL", "POST", "/api/auth/login", "FAIL",
                    "用户登录失败（用户名或密码错误）: " + username);
            throw new BusinessException(401, "用户名或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            auditLogService.recordWithActor(
                    user.getId(), user.getUsername(),
                    "AUTH", "LOGIN_DISABLED", "POST", "/api/auth/login", "FAIL",
                    "停用账号尝试登录: " + username);
            throw new BusinessException(403, "账号已被停用，请联系平台管理员");
        }
        List<String> roles = sysUserMapper.findRoleCodesByUserId(user.getId());
        LoginUser loginUser = new LoginUser(user.getId(), user.getUsername(), user.getRealName(), roles);
        String token = jwtTokenProvider.createToken(loginUser);
        auditLogService.recordWithActor(
                user.getId(), user.getUsername(),
                "AUTH", "LOGIN", "POST", "/api/auth/login", "SUCCESS",
                "用户登录成功: " + username);
        return Map.of(
                "token", token,
                "user", loginUser
        );
    }

    public List<Map<String, Object>> listUsers(String roleCode) {
        List<SysUser> users = sysUserMapper.selectList(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getStatus, 1)
                .orderByAsc(SysUser::getId));
        return users.stream()
                .map(u -> {
                    List<String> roles = sysUserMapper.findRoleCodesByUserId(u.getId());
                    return Map.<String, Object>of(
                            "id", u.getId(),
                            "username", u.getUsername(),
                            "realName", u.getRealName(),
                            "email", u.getEmail() == null ? "" : u.getEmail(),
                            "roles", roles
                    );
                })
                .filter(m -> roleCode == null || roleCode.isBlank() || ((List<?>) m.get("roles")).contains(roleCode))
                .toList();
    }
}
