package com.local.cicd;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class CicdApplication {
    public static void main(String[] args) {
        SpringApplication.run(CicdApplication.class, args);
    }
}
