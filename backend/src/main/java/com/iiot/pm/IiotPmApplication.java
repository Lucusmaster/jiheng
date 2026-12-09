package com.iiot.pm;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@MapperScan("com.iiot.pm.modules.**.mapper")
public class IiotPmApplication {
    public static void main(String[] args) {
        SpringApplication.run(IiotPmApplication.class, args);
    }
}
