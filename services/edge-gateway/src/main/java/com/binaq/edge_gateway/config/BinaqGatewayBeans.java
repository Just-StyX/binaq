package com.binaq.edge_gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.authority.mapping.GrantedAuthoritiesMapper;
import org.springframework.security.oauth2.core.oidc.user.OidcUserAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.WebExceptionHandler;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.session.CookieWebSessionIdResolver;
import org.springframework.web.server.session.WebSessionIdResolver;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Configuration
public class BinaqGatewayBeans {
    private final CorsProperties corsProperties;
    public BinaqGatewayBeans(CorsProperties corsProperties) {
        this.corsProperties = corsProperties;
    }

    @Bean
    public CorsWebFilter corsFilter() {
        CorsConfiguration corsConfiguration = new CorsConfiguration();
        corsConfiguration.setAllowedOriginPatterns(corsProperties.allowedOrigins());
        corsConfiguration.setAllowedMethods(corsProperties.allowedMethods());
        corsConfiguration.setAllowedHeaders(corsProperties.allowedHeaders());
        corsConfiguration.setAllowCredentials(true);
        corsConfiguration.setMaxAge(Duration.ofHours(1));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", corsConfiguration);

        return new CorsWebFilter(source);
    }

    @Bean
    public WebFilter csrfCookieWebFilter() {
        return (exchange, chain) -> {
            HttpMethod method = exchange.getRequest().getMethod();

            if (method == HttpMethod.GET || method == HttpMethod.HEAD || method == HttpMethod.OPTIONS) {
                return chain.filter(exchange);
            }
            Mono<CsrfToken> csrfTokenMono = exchange.getAttributeOrDefault(CsrfToken.class.getName(), Mono.empty());
            return csrfTokenMono
                    .flatMap(token -> {
                        exchange.getResponse().getHeaders().set("X-CSRF-HEADER-SYNC", "synchronized");
                        exchange.getResponse().getHeaders().set(token.getHeaderName(), token.getToken());
                        return chain.filter(exchange);
                    })
                    .switchIfEmpty(Mono.defer(() -> chain.filter(exchange)));
        };
    }

    @Bean
    public WebSessionIdResolver webSessionIdResolver() {
        CookieWebSessionIdResolver resolver = new CookieWebSessionIdResolver();
        resolver.setCookieName("JSESSIONID");
        resolver.setCookieMaxAge(Duration.ofHours(1));
        resolver.addCookieInitializer(builder -> builder
                .sameSite("Lax")
                .secure(true)
                .httpOnly(true)
                .path("/")
        );
        return resolver;
    }

    @Bean
    public GrantedAuthoritiesMapper grantedAuthoritiesMapper() {
        return (authorities -> {
            HashSet<GrantedAuthority> grantedAuthorities = new HashSet<>(authorities);
            for (GrantedAuthority authority : authorities) {
                switch (authority) {
                    case OidcUserAuthority oidcUserAuthority -> {
                        if (oidcUserAuthority.getAttributes().get("realm_access") instanceof Map<?, ?> realmAccess
                                && realmAccess.get("roles") instanceof Collection<?> roles) {

                            roles.forEach(role -> {
                                String cleanRole = role.toString().toUpperCase();
                                grantedAuthorities.add(new SimpleGrantedAuthority("ROLE_" + cleanRole));
                            });
                        }
                    }
                    default -> {}
                }
            }
            return grantedAuthorities;
        });
    }

    @Bean
    public Converter<Jwt, ? extends AbstractAuthenticationToken> jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        JwtGrantedAuthoritiesConverter defaultAuthoritiesConverter = new JwtGrantedAuthoritiesConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Collection<GrantedAuthority> authorities = defaultAuthoritiesConverter.convert(jwt);
            Map<String, Object> realmAccess = jwt.getClaim("realm_access");
            if (realmAccess != null && realmAccess.get("roles") instanceof Collection<?> roles) {
                Set<SimpleGrantedAuthority> keycloakRoles = roles.stream()
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role.toString().toUpperCase()))
                        .collect(Collectors.toSet());
                authorities.addAll(keycloakRoles);
            }
            return authorities;
        });
        return converter;
    }

    @Bean
    @Order(-2) // Runs before DefaultErrorWebExceptionHandler
    public WebExceptionHandler invalidatedSessionExceptionHandler() {
        return (exchange, ex) -> {
            if (ex instanceof IllegalStateException
                    && ex.getMessage() != null
                    && ex.getMessage().contains("Session was invalidated")) {
                if (exchange.getResponse().isCommitted()) {
                    return Mono.empty();
                }
                exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                return exchange.getResponse().setComplete();
            }
            return Mono.error(ex);
        };
    }

}
