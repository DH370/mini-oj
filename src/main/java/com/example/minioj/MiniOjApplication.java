package com.example.minioj;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class MiniOjApplication {

    public static void main(String[] args) {
        SpringApplication.run(MiniOjApplication.class, args);
    }
}
