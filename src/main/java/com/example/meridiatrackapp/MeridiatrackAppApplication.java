package com.example.meridiatrackapp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

// Scan élargi à com.example pour inclure le serveur MCP du backlog (com.example.backlogmcp).
@SpringBootApplication(scanBasePackages = "com.example")
public class MeridiatrackAppApplication {

    public static void main(String[] args) {
        SpringApplication.run(MeridiatrackAppApplication.class, args);
    }
}
