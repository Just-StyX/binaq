package main

import (
	"context"
	"log"
	"net"
	"net/http"
	"os"

	mediaGrpc "binaq/media-server/internal/grpc"
	"binaq/media-server/internal/telemetry"
	"binaq/media-server/internal/vault"
	"binaq/media-server/internal/transcoder"
	"binaq/media-server/internal/auth"
	"binaq/media-server/internal/webrtc"
	mediav1 "binaq/media-server/proto/media/v1"

	amqp "github.com/rabbitmq/amqp091-go"
	"go.opentelemetry.io/contrib/instrumentation/google.golang.org/grpc/otelgrpc"

	"google.golang.org/grpc"
)

func main() {
	ctx := context.Background()
	tp, err := telemetry.InitTracer(ctx, "media-server-service")
	if err != nil {
		log.Fatalf("Failed to initialize OpenTelemetry tracer: %v", err)
	}
	defer func() {
		_ = tp.Shutdown(ctx)
	}()

	
	
	secrets, err := vault.LoadSecrets()
	if err != nil {
		log.Fatalf("Failed to load secrets from Vault: %v", err)
	}

	mediaRoot := getEnv("MEDIA_STORAGE_ROOT", "./storage/media")

	// Connect to RabbitMQ using Vault credentials
	if conn, err := amqp.Dial(secrets.RabbitMQURL); err == nil {
		defer conn.Close()
		if ch, err := conn.Channel(); err == nil {
			defer ch.Close()
			ffmpegWorker := &transcoder.Worker{
				OutputRoot: mediaRoot,
				RMQChannel: ch,
			}
			go func() {
				if err := ffmpegWorker.StartConsumer(ctx); err != nil {
					log.Printf("FFmpeg consumer stopped: %v", err)
				}
			}()
		}
	} else {
		log.Printf("Warning: RabbitMQ unavailable at startup: %v", err)
	}

	jwksURL := getEnv("KC_JWK_SET_URI", "http://keycloak:8080/auth/realms/binaq/protocol/openid-connect/certs")
	verifier, err := auth.NewVerifier(ctx, jwksURL)
	if err != nil {
	    log.Fatalf("Failed to initialize JWKS verifier: %v", err)
	}
	roomManager := webrtc.NewRoomManager()
	roomManager.Verifier = verifier

	// 1. Start gRPC server on :50053
	lis, err := net.Listen("tcp", ":50053")
	if err != nil {
		log.Fatalf("Failed to listen on :50053: %v", err)
	}

	grpcServer := grpc.NewServer(
		grpc.StatsHandler(otelgrpc.NewServerHandler()),
	)
	mediav1.RegisterMediaServiceServer(grpcServer, &mediaGrpc.Server{
		CDNBaseURL:    getEnv("CDN_BASE_URL", "http://localhost:8090/stream"),
		SignalingHost: getEnv("SIGNALING_HOST", "ws://localhost:8090"),
		SigningSecret: secrets.SigningSecret,
		Rooms:         roomManager,
	})

	go func() {
		log.Println("Binaq Media gRPC Server listening on :50053")
		if err := grpcServer.Serve(lis); err != nil {
			log.Fatalf("gRPC serve failed: %v", err)
		}
	}()

	// 2. Start HTTP/WebSocket server for Pion WebRTC signaling & HLS segment delivery on :8090
	mux := http.NewServeMux()
	mux.HandleFunc("/ws/live", roomManager.HandleSignalingWS)
	mux.Handle("/stream/", http.StripPrefix("/stream/", http.FileServer(http.Dir(mediaRoot))))

	log.Println("Binaq Media HTTP/WebRTC Signaling Server listening on :8090")
	if err := http.ListenAndServe(":8090", mux); err != nil {
		log.Fatalf("HTTP serve failed: %v", err)
	}
}

func getEnv(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
