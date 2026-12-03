FROM golang:1.27-bookworm AS builder
WORKDIR /workspace
COPY services/code-runner-service/go.mod services/code-runner-service/go.sum ./
RUN go mod download

COPY services/code-runner-service ./
RUN CGO_ENABLED=0 GOOS=linux go build -o /usr/local/bin/code-runner ./cmd/server

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends \
    ca-certificates gcc libc6-dev rustc cargo default-jdk-headless golang-go python3 \
    && rm -rf /var/lib/apt/lists/*

RUN useradd -m -u 1005 sandbox
COPY --from=builder /usr/local/bin/code-runner /usr/local/bin/code-runner
USER sandbox
EXPOSE 50055
CMD ["code-runner"]
