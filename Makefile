SHELL := /usr/bin/env bash
-include .env.test
export

.PHONY: help build-java build-images up seed-vault seed-db bootstrap logs \
        test-java test-rust test-go smoke-test verify down clean

# Directory paths
GATEWAY_DIR     := services/edge-gateway
COMPOSITION_DIR := services/composition-layer

help: ## Show available Binaq commands
	@grep -E '^[a-zA-Z_-]+:.*?## .*$$' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "\033[36m%-18s\033[0m %s\n", $$1, $$2}'

build-java: ## Build Spring Boot OCI images using Cloud Native Buildpacks
	@echo ">>> Building edge-gateway OCI image via Buildpacks..."
	cd $(GATEWAY_DIR) && ./gradlew bootBuildImage --imageName=binaq/edge-gateway:latest
	@echo ">>> Building composition-layer OCI image via Buildpacks..."
	cd $(COMPOSITION_DIR) && ./gradlew bootBuildImage --imageName=binaq/composition-layer:latest

build-images: build-java ## Build all Java, Rust, Go, and Angular images
	docker compose build

up: ## Start all infrastructure and microservices in detached mode
	docker compose up -d

seed-vault: ## Populate HashiCorp Vault KV v2 secrets
	@chmod +x infra/vault/init-vault.sh
	./infra/vault/init-vault.sh

seed-db: ## Wait for PostgreSQL and load sample LMS/LXP/Analytics schemas
	@echo ">>> Waiting for binaq-postgres to accept connections..."
	@until docker exec binaq-postgres pg_isready -U binaq_admin > /dev/null 2>&1; do sleep 1; done
	@echo ">>> Applying LMS, LXP, and Analytics schemas..."
	docker exec -i binaq-postgres psql -U binaq_admin -d binaq_lms < services/lms-core-service/migrations/001_init_lms.sql
	docker exec -i binaq-postgres psql -U binaq_admin -d binaq_lxp < services/lxp-overlay-service/migrations/001_init_lxp.sql
	docker exec -i binaq-postgres psql -U binaq_admin -d binaq_analytics < services/analytics-notification-service/migrations/001_init_analytics_notifications.sql
	@echo ">>> Seeding binaq_lms and binaq_lxp..."
	docker exec -i binaq-postgres psql -U binaq_admin < infra/postgres/seed.sql
	@echo ">>> Database seeding complete."

bootstrap: build-images ## One-command full stack build, boot, Vault seed, and DB seed
	@echo ">>> Starting infrastructure services (Postgres, Redis, RabbitMQ, Vault, Keycloak)..."
	docker compose up -d postgres redis rabbitmq vault keycloak
	$(MAKE) seed-vault
	$(MAKE) seed-db
	@echo ">>> Starting application microservices and Nginx edge proxy..."
	docker compose up -d
	@echo ">>> Binaq is live at http://localhost (Login: learner1 / password123)"

logs: ## Tail logs across all Binaq containers
	docker compose logs -f --tail=100

test-java: ## Run Gradle unit tests for edge-gateway and composition-layer
	cd $(GATEWAY_DIR) && ./gradlew test
	cd $(COMPOSITION_DIR) && ./gradlew test

test-rust: ## Run Cargo unit tests for Rust gRPC microservices
	cd services/lms-core-service && cargo test
	cd services/lxp-overlay-service && cargo test
	cd services/analytics-notification-service && cargo test

test-go: ## Run Go unit tests for media-server-service
	cd services/media-server-service && go test ./...
	cd services/code-runner-service && go test ./...

smoke-test: ## Run 15-stage end-to-end smoke test against running stack
	@test -n "$(CLIENT_SECRET)" || (echo "Error: CLIENT_SECRET is not set. Export CLIENT_SECRET or add it to .env.test" && exit 1)
	@chmod +x scripts/smoke-test.sh
	./scripts/smoke-test.sh

verify: test-java test-rust test-go smoke-test ## Run all unit tests and end-to-end smoke tests

down: ## Stop all Binaq containers
	docker compose down

clean: ## Stop containers and wipe all local volumes (Postgres, Media, Angular static)
	docker compose down -v

