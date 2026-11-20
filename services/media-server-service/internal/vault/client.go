package vault

import (
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"strings"
	"time"
)

type kvV2Response struct {
	Data struct {
		Data map[string]string `json:"data"`
	} `json:"data"`
}

type MediaSecrets struct {
	RabbitMQURL   string
	SigningSecret []byte
}

func readKVPath(client *http.Client, vaultAddr, vaultToken, path string) (map[string]string, error) {
	url := fmt.Sprintf("%s/v1/secret/data/%s", strings.TrimRight(vaultAddr, "/"), path)
	req, err := http.NewRequest(http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("X-Vault-Token", vaultToken)

	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("vault returned HTTP %d for path %s", resp.StatusCode, path)
	}

	var parsed kvV2Response
	if err := json.NewDecoder(resp.Body).Decode(&parsed); err != nil {
		return nil, err
	}
	return parsed.Data.Data, nil
}

func LoadSecrets() (*MediaSecrets, error) {
	vaultAddr := getEnv("VAULT_ADDR", "http://localhost:8200")
	vaultToken := getEnv("VAULT_TOKEN", "binaq-dev-root-token")

	client := &http.Client{Timeout: 5 * time.Second}

	// 1. Read shared credentials (secret/application)
	secrets, err := readKVPath(client, vaultAddr, vaultToken, "application")
	if err != nil {
		return nil, fmt.Errorf("read secret/application: %w", err)
	}

	// 2. Merge optional media-server overrides (secret/media-server)
	if svcSecrets, err := readKVPath(client, vaultAddr, vaultToken, "media-server"); err == nil {
		for k, v := range svcSecrets {
			secrets[k] = v
		}
	}

	rmqUser := secrets["rmq-user"]
	rmqPass := secrets["rmq-pass"]
	rmqHost := secrets["rmq-host"]
	if rmqHost == "" {
		rmqHost = "localhost"
	}
	rmqPort := secrets["rmq-port"]
	if rmqPort == "" {
		rmqPort = "5672"
	}

	signingSecret := secrets["MEDIA_SIGNING_SECRET"]
	if rmqUser == "" || rmqPass == "" || signingSecret == "" {
		return nil, fmt.Errorf("missing required Vault keys (rmq-user, rmq-pass, or MEDIA_SIGNING_SECRET)")
	}

	return &MediaSecrets{
		RabbitMQURL:   fmt.Sprintf("amqp://%s:%s@%s:%s/", rmqUser, rmqPass, rmqHost, rmqPort),
		SigningSecret: []byte(signingSecret),
	}, nil
}

func getEnv(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
