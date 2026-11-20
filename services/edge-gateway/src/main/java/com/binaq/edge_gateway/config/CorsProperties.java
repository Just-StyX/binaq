package com.binaq.edge_gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "binaq.properties.cors")
public record CorsProperties(
        List<String> allowedOrigins, List<String> allowedMethods, List<String> allowedHeaders
) {
}
