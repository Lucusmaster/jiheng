package com.iiot.pm.modules.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.modules.auth.entity.OperationLog;
import com.iiot.pm.modules.auth.mapper.OperationLogMapper;
import com.iiot.pm.modules.auth.security.LoginUser;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final OperationLogMapper operationLogMapper;

    public void record(String module, String action, String httpMethod, String uri, String detail) {
        LoginUser current = SecurityUtils.getCurrentUser();
        OperationLog log = new OperationLog();
        log.setUserId(current != null ? current.getUserId() : null);
        log.setUsername(current != null ? current.getUsername() : "system");
        log.setModule(module);
        log.setAction(action);
        log.setHttpMethod(httpMethod);
        log.setRequestUri(uri);
        log.setResultStatus("SUCCESS");
        log.setCostMs(0);
        log.setDetail(detail);
        log.setCreatedAt(LocalDateTime.now());
        operationLogMapper.insert(log);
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
