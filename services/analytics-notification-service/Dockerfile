FROM rust:1.98-slim-bookworm AS builder

RUN apt-get update && apt-get install -y protobuf-compiler pkg-config libssl-dev && rm -rf /var/lib/apt/lists/*

WORKDIR /workspace
COPY proto ./proto
COPY services/analytics-notification-service ./services/analytics-notification-service

WORKDIR /workspace/services/analytics-notification-service
RUN cargo build --release

FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y ca-certificates libssl3 && rm -rf /var/lib/apt/lists/*

COPY --from=builder /workspace/services/analytics-notification-service/target/release/analytics-notification-service /usr/local/bin/analytics-notification-service

EXPOSE 50054
CMD ["analytics-notification-service"]