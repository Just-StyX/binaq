package com.binaq.edge_gateway.config;

import com.nimbusds.jwt.SignedJWT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.ReactiveOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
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
    public Mono<CurrentUserDto> getCurrentUser(
            @AuthenticationPrincipal OidcUser oidcUser,
            OAuth2AuthenticationToken authToken) {

        if (oidcUser == null || authToken == null) {
            return Mono.just(new CurrentUserDto("", "Learner", List.of("STUDENT"), false, false));
        }

        String username = oidcUser.getPreferredUsername() != null
                ? oidcUser.getPreferredUsername()
                : oidcUser.getSubject();

        return authorizedClientService
                .<OAuth2AuthorizedClient>loadAuthorizedClient(
                        authToken.getAuthorizedClientRegistrationId(),
                        authToken.getName())
                .map(client -> extractRoles(client))
                .defaultIfEmpty(List.of())
                .map(roles -> {
                    boolean canAuthor = roles.stream().anyMatch(r ->
                            "INSTRUCTOR".equalsIgnoreCase(r)
                                    || "ADMIN".equalsIgnoreCase(r)
                                    || "ADMINISTRATION".equalsIgnoreCase(r));

                    CurrentUserDto dto = new CurrentUserDto(
                            oidcUser.getSubject(),
                            username,
                            roles,
                            canAuthor,
                            true
                    );
                    return dto;
                });
    }

    private List<String> extractRoles(OAuth2AuthorizedClient client) {
        if (client == null || client.getAccessToken() == null) {
            return List.of();
        }
        try {
            SignedJWT signedJWT = SignedJWT.parse(client.getAccessToken().getTokenValue());
            Object realmAccessObj = signedJWT.getJWTClaimsSet().getClaim("realm_access");
            if (realmAccessObj instanceof Map<?, ?> realmAccess
                    && realmAccess.get("roles") instanceof List<?> list) {
                return list.stream().map(Object::toString).toList();
            }
        } catch (Exception e) {
            log.warn("Failed to parse access token roles: {}", e.getMessage());
        }
        return List.of();
    }
}
