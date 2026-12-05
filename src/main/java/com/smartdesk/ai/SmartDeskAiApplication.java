package com.smartdesk.ai;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.smartdesk.ai.mapper")
public class SmartDeskAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartDeskAiApplication.class, args);
    }
}
