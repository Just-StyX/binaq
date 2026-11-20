package com.binaq.edge_gateway.config;

import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

@RestController
public class UserInfoController {
    private static final Logger log = LoggerFactory.getLogger(UserInfoController.class);

    private final ReactiveOAuth2AuthorizedClientService authorizedClientService;

    public UserInfoController(ReactiveOAuth2AuthorizedClientService authorizedClientService) {
        this.authorizedClientService = authorizedClientService;
    }

    @GetMapping("/api/me")
    public Mono<CurrentUserDto> getCurrentUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Mono.just(unauthenticatedDto());
        }

        // 1. Browser BFF Session (OAuth2 Login)
        if (authentication instanceof OAuth2AuthenticationToken authToken
                && authentication.getPrincipal() instanceof OidcUser oidcUser) {
            String username = oidcUser.getPreferredUsername() != null
                    ? oidcUser.getPreferredUsername()
                    : oidcUser.getSubject();

            return authorizedClientService
                    .<OAuth2AuthorizedClient>loadAuthorizedClient(
                            authToken.getAuthorizedClientRegistrationId(),
                            authToken.getName())
                    .map(this::extractRolesFromClient)
                    .defaultIfEmpty(List.of())
                    .map(roles -> buildAuthenticatedDto(oidcUser.getSubject(), username, roles));
        }

        // 2. Direct Bearer Token (CLI / Smoke Test / API Client)
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Jwt jwt = jwtAuth.getToken();
            String username = jwt.getClaimAsString("preferred_username");
            if (username == null || username.isBlank()) {
                username = jwt.getSubject();
            }
            List<String> roles = extractRolesFromClaims(jwt.getClaims());
            return Mono.just(buildAuthenticatedDto(jwt.getSubject(), username, roles));
        }

        return Mono.just(unauthenticatedDto());
    }

    private CurrentUserDto buildAuthenticatedDto(String userId, String username, List<String> roles) {
        boolean canAuthor = roles.stream().anyMatch(r ->
                "INSTRUCTOR".equalsIgnoreCase(r)
                        || "ADMIN".equalsIgnoreCase(r)
                        || "ADMINISTRATION".equalsIgnoreCase(r));
        return new CurrentUserDto(userId, username, roles, canAuthor, true);
    }

    private CurrentUserDto unauthenticatedDto() {
        return new CurrentUserDto("", "Learner", List.of("STUDENT"), false, false);
    }

    private List<String> extractRolesFromClient(OAuth2AuthorizedClient client) {
        if (client == null || client.getAccessToken() == null) {
            return List.of();
        }
        try {
            SignedJWT signedJWT = SignedJWT.parse(client.getAccessToken().getTokenValue());
            return extractRolesFromClaims(signedJWT.getJWTClaimsSet().getClaims());
        } catch (Exception e) {
            log.warn("Failed to parse access token roles: {}", e.getMessage());
            return List.of();
        }
    }

    private List<String> extractRolesFromClaims(Map<String, Object> claims) {
        if (claims == null) {
            return List.of();
        }
        Object realmAccessObj = claims.get("realm_access");
        if (realmAccessObj instanceof Map<?, ?> realmAccess
                && realmAccess.get("roles") instanceof List<?> list) {
            return list.stream().map(Object::toString).toList();
        }
        return List.of();
    }
}