package com.local.cicd.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "cicd")
public record CicdProperties(String home, String secretKey) {
}
