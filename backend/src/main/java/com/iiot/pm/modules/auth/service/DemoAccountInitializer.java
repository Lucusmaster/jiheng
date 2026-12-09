package com.iiot.pm.modules.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iiot.pm.modules.auth.entity.SysUser;
import com.iiot.pm.modules.auth.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class DemoAccountInitializer implements ApplicationRunner {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;

    @Value("${iiot.security.allow-demo-init:true}")
    private boolean allowDemoInit;

    @Value("${iiot.security.demo-init-password:IiotDemo@2026}")
    private String demoInitPassword;

    @Override
    public void run(ApplicationArguments args) {
        if (!allowDemoInit) {
            return;
        }
        List<SysUser> uninitialized = sysUserMapper.selectList(
                new LambdaQueryWrapper<SysUser>().eq(SysUser::getPasswordHash, "__INIT_FROM_ENV__"));
        if (uninitialized.isEmpty()) {
            return;
        }
        String encoded = passwordEncoder.encode(demoInitPassword);
        for (SysUser user : uninitialized) {
            user.setPasswordHash(encoded);
            sysUserMapper.updateById(user);
        }
        log.info("Initialized {} demo accounts with BCrypt password from configuration.", uninitialized.size());
    }
}
