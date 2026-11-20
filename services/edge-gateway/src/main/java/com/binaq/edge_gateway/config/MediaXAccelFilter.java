package com.binaq.edge_gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import reactor.core.publisher.Mono;

import java.util.stream.Collectors;

@Component
public class MediaXAccelFilter extends AbstractGatewayFilterFactory<MediaXAccelFilter.Config> {

    private static final Logger log = LoggerFactory.getLogger(MediaXAccelFilter.class);

    public MediaXAccelFilter() {
        super(Config.class);
    }

    public static class Config {
        private String internalPrefix = "/internal-go-stream";

        public String getInternalPrefix() {
            return internalPrefix;
        }

        public void setInternalPrefix(String internalPrefix) {
            this.internalPrefix = internalPrefix;
        }
    }

    @Override
    public GatewayFilter apply(Config config) {
        return (exchange, chain) -> ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(auth -> auth != null && auth.isAuthenticated())
                .flatMap(auth -> {
                    String rawPath = exchange.getRequest().getPath().value();

                    // Prevent path traversal attacks (e.g. /stream/../../secret)
                    if (rawPath.contains("..")) {
                        exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
                        return exchange.getResponse().setComplete();
                    }

                    // Preserve /{tenantId}/{mediaId}/file.ts after /stream
                    String relativeMediaPath = rawPath.replaceFirst("^/stream", "");
                    String xAccelPath = config.getInternalPrefix() + relativeMediaPath;

                    String roles = auth.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .collect(Collectors.joining(","));

                    ServerHttpResponse response = exchange.getResponse();
                    response.setStatusCode(HttpStatus.OK);
                    response.getHeaders().set("X-User-Id", auth.getName());
                    response.getHeaders().set("X-User-Role", roles);
                    response.getHeaders().set("X-Accel-Redirect", xAccelPath);

                    log.debug("Dispatched X-Accel-Redirect [{}] for user [{}]", xAccelPath, auth.getName());
                    return response.setComplete();
                })
                .switchIfEmpty(Mono.defer(() -> {
                    exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                    return exchange.getResponse().setComplete();
                }));
    }
}

