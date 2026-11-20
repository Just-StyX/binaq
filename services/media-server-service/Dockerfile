# syntax=docker/dockerfile:1
FROM golang:1.27-bookworm AS builder

WORKDIR /workspace
COPY services/media-server-service/go.mod services/media-server-service/go.sum ./services/media-server-service/
WORKDIR /workspace/services/media-server-service
RUN go mod download

COPY services/media-server-service ./
RUN CGO_ENABLED=0 GOOS=linux go build -o /usr/local/bin/media-server ./cmd/server

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg ca-certificates && rm -rf /var/lib/apt/lists/*

WORKDIR /app
RUN mkdir -p /app/storage/media
COPY --from=builder /usr/local/bin/media-server /usr/local/bin/media-server

EXPOSE 50053 8090
CMD ["media-server"]
