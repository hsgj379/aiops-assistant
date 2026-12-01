package com.aiops.assistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class AiopsAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(AiopsAssistantApplication.class, args);
    }
}
