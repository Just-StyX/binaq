# syntax=docker/dockerfile:1
FROM rust:1.98-slim-bookworm AS builder

RUN apt-get update && apt-get install -y protobuf-compiler pkg-config libssl-dev && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace
COPY proto ./proto
COPY services/lxp-overlay-service ./services/lxp-overlay-service

WORKDIR /workspace/services/lxp-overlay-service
RUN cargo build --release

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y ca-certificates libssl3 && rm -rf /var/lib/apt/lists/*

COPY --from=builder /workspace/services/lxp-overlay-service/target/release/lxp-overlay-service /usr/local/bin/app

EXPOSE 50052
CMD ["app"]
