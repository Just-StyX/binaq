package com.binaq.edge_gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.oidc.web.server.logout.OidcClientInitiatedServerLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.HttpStatusServerEntryPoint;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authentication.RedirectServerAuthenticationSuccessHandler;
import org.springframework.security.web.server.authentication.logout.RedirectServerLogoutSuccessHandler;
import org.springframework.security.web.server.csrf.CookieServerCsrfTokenRepository;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.util.matcher.PathPatternParserServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

import java.net.URI;

@Configuration
public class BinaqSecurityConfiguration {

    @Bean
    public SecurityWebFilterChain springSecurityFilterChain(
            ServerHttpSecurity httpSecurity,
            @Value("${binaq.properties.logout-url}") String logoutUrl,
            @Value("${binaq.properties.post-logout-redirect-uri:http://localhost/}") String postLogoutRedirectUri
    ) {
        CookieServerCsrfTokenRepository csrfTokenRepository = CookieServerCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokenRepository.setCookieName("XSRF-TOKEN");
        csrfTokenRepository.setCookiePath("/");

        httpSecurity
                .cors(Customizer.withDefaults())
                .authorizeExchange(exchange -> exchange
                        .pathMatchers(
                                "/", "/index.html", "/api/me",
                                "/login/oauth2/code/**", "/oauth2/**", "/oauth2/authorization/**", "/.well-known/**",
                                "/favicon.ico", "/**/*.js", "/**/*.css", "**/oauth2-redirect.html",
                                "/actuator/**", "/error/**", "/assets/**", "/api/v1/public/**",
                                "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/webjars/**"
                        ).permitAll()
                        .anyExchange().authenticated()
                )
                .exceptionHandling(exceptionHandlingSpec -> exceptionHandlingSpec
                        .authenticationEntryPoint((exchange, e) -> {
                            String path = exchange.getRequest().getPath().value();
                            if (path.startsWith("/internal") || path.startsWith("/api/")) {
                                return new HttpStatusServerEntryPoint(HttpStatus.UNAUTHORIZED)
                                        .commence(exchange, e);
                            }
                            return new RedirectServerAuthenticationEntryPoint("/oauth2/authorization/keycloak")
                                    .commence(exchange, e);
                        })
                )
                .oauth2Login(oauth2 -> oauth2
                        .authenticationSuccessHandler(
                                new RedirectServerAuthenticationSuccessHandler("/dashboard")
                        )
                )
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
                .logout(logoutSpec -> logoutSpec
                        .requiresLogout(new PathPatternParserServerWebExchangeMatcher("/logout", HttpMethod.GET))
                        .logoutSuccessHandler((exchange, authentication) -> {
                            UriComponentsBuilder builder = UriComponentsBuilder
                                    .fromUriString(logoutUrl)
                                    .queryParam("post_logout_redirect_uri", postLogoutRedirectUri);

                            if (authentication != null
                                    && authentication.getPrincipal() instanceof OidcUser oidcUser
                                    && oidcUser.getIdToken() != null) {
                                builder.queryParam("id_token_hint", oidcUser.getIdToken().getTokenValue());
                            }

                            RedirectServerLogoutSuccessHandler successHandler = new RedirectServerLogoutSuccessHandler();
                            successHandler.setLogoutSuccessUrl(builder.build(true).toUri());
                            return successHandler.onLogoutSuccess(exchange, authentication);
                        })
                )
                .csrf(csrfSpec -> csrfSpec
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler() {
                            @Override
                            public Mono<String> resolveCsrfTokenValue(ServerWebExchange exchange, CsrfToken csrfToken) {
                                return super.resolveCsrfTokenValue(exchange, csrfToken)
                                        .switchIfEmpty(Mono.defer(() -> {
                                            var xsrfCookie = exchange.getRequest().getCookies().getFirst("XSRF-TOKEN");
                                            if (xsrfCookie != null && !xsrfCookie.getValue().isEmpty()) {
                                                return Mono.just(xsrfCookie.getValue());
                                            }
                                            return Mono.empty();
                                        }));
                            }
                        })
                        .requireCsrfProtectionMatcher(exchange -> {
                            if (exchange.getRequest().getPath().value().startsWith("/api/v1/public/")) {
                                return ServerWebExchangeMatcher.MatchResult.notMatch();
                            }
                            HttpMethod method = exchange.getRequest().getMethod();
                            boolean isStateChanging = HttpMethod.POST.equals(method) ||
                                    HttpMethod.PUT.equals(method) ||
                                    HttpMethod.DELETE.equals(method) ||
                                    HttpMethod.PATCH.equals(method);

                            return isStateChanging
                                    ? ServerWebExchangeMatcher.MatchResult.match()
                                    : ServerWebExchangeMatcher.MatchResult.notMatch();
                        })
                )
                .addFilterAfter((exchange, chain) -> {
                    Mono<CsrfToken> csrfToken = exchange.getAttributeOrDefault(CsrfToken.class.getName(), Mono.empty());
                    return csrfToken
                            .doOnNext(token -> {
                                String rawTokenValue = token.getToken();
                                exchange.getResponse().getHeaders().set("X-CSRF-HEADER-SYNC", "synchronized");
                            })
                            .then(chain.filter(exchange));
                }, SecurityWebFiltersOrder.CSRF);

        return httpSecurity.build();
    }

}
