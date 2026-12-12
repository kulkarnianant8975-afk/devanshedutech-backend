package com.devanshedutech;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class DevanshEduTechApplication {

    public static void main(String[] args) {
        SpringApplication.run(DevanshEduTechApplication.class, args);
    }
}
