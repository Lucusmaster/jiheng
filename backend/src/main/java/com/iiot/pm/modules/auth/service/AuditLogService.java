package com.iiot.pm.modules.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.modules.auth.entity.OperationLog;
import com.iiot.pm.modules.auth.mapper.OperationLogMapper;
import com.iiot.pm.modules.auth.security.LoginUser;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final OperationLogMapper operationLogMapper;

    public void record(String module, String action, String httpMethod, String uri, String detail) {
        LoginUser current = SecurityUtils.getCurrentUser();
        recordWithActor(
                current != null ? current.getUserId() : null,
                current != null ? current.getUsername() : "system",
                module, action, httpMethod, uri, "SUCCESS", detail);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(String module, String action, String httpMethod, String uri, String detail) {
        LoginUser current = SecurityUtils.getCurrentUser();
        recordWithActor(
                current != null ? current.getUserId() : null,
                current != null ? current.getUsername() : "anonymous",
                module, action, httpMethod, uri, "FAIL", detail);
    }

    public void recordWithActor(Long userId, String username, String module, String action,
                                String httpMethod, String uri, String resultStatus, String detail) {
        OperationLog log = new OperationLog();
        log.setUserId(userId);
        log.setUsername(StringUtils.hasText(username) ? username : "system");
        log.setModule(module);
        log.setAction(action);
        log.setHttpMethod(httpMethod);
        log.setRequestUri(uri);
        log.setResultStatus(StringUtils.hasText(resultStatus) ? resultStatus : "SUCCESS");
        log.setCostMs(0);
        log.setClientIp(resolveClientIp());
        log.setDetail(detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail);
        log.setCreatedAt(LocalDateTime.now());
        operationLogMapper.insert(log);
    }

    private String resolveClientIp() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) {
            return "internal";
        }
        HttpServletRequest req = attrs.getRequest();
        String xff = req.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(xff)) {
            return xff.split(",")[0].trim();
        }
        String realIp = req.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return req.getRemoteAddr();
    }

    public PageResult<OperationLog> pageLogs(int page, int size, String module, String username) {
        LambdaQueryWrapper<OperationLog> qw = new LambdaQueryWrapper<OperationLog>()
                .eq(StringUtils.hasText(module), OperationLog::getModule, module)
                .like(StringUtils.hasText(username), OperationLog::getUsername, username)
                .orderByDesc(OperationLog::getCreatedAt)
                .orderByDesc(OperationLog::getId);
        return PageResult.of(operationLogMapper.selectPage(new Page<>(page, size), qw));
    }
}
