package auth

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"strings"

	"github.com/MicahParks/keyfunc/v3"
	"github.com/golang-jwt/jwt/v5"
)

type UserClaims struct {
	UserID   string
	Username string
	Roles    []string
}

func (u *UserClaims) HasRole(target string) bool {
	for _, r := range u.Roles {
		if strings.EqualFold(r, target) {
			return true
		}
	}
	return false
}

type Verifier struct {
	jwks keyfunc.Keyfunc
}

func NewVerifier(ctx context.Context, jwksURL string) (*Verifier, error) {
	k, err := keyfunc.NewDefaultCtx(ctx, []string{jwksURL})
	if err != nil {
		return nil, fmt.Errorf("init jwks from %s: %w", jwksURL, err)
	}
	return &Verifier{jwks: k}, nil
}

func (v *Verifier) VerifyRequest(r *http.Request) (*UserClaims, error) {
	rawToken := ""
	if authHeader := r.Header.Get("Authorization"); strings.HasPrefix(authHeader, "Bearer ") {
		rawToken = strings.TrimPrefix(authHeader, "Bearer ")
	} else if qToken := r.URL.Query().Get("token"); qToken != "" {
		rawToken = qToken
	}

	if rawToken == "" {
		return nil, errors.New("missing bearer token")
	}

	token, err := jwt.Parse(rawToken, v.jwks.Keyfunc)
	if err != nil || !token.Valid {
		return nil, fmt.Errorf("invalid jwt: %w", err)
	}

	claimsMap, ok := token.Claims.(jwt.MapClaims)
	if !ok {
		return nil, errors.New("invalid token claims")
	}

	sub, _ := claimsMap["sub"].(string)
	username, _ := claimsMap["preferred_username"].(string)
	if username == "" {
		username = sub
	}

	var roles []string
	if realmAccess, ok := claimsMap["realm_access"].(map[string]any); ok {
		if rawRoles, ok := realmAccess["roles"].([]any); ok {
			for _, role := range rawRoles {
				if roleStr, ok := role.(string); ok {
					roles = append(roles, roleStr)
				}
			}
		}
	}

	return &UserClaims{
		UserID:   sub,
		Username: username,
		Roles:    roles,
	}, nil
}
