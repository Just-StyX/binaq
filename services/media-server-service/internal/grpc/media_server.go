package grpc

import (
	"context"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"time"

	"binaq/media-server/internal/webrtc"
	mediav1 "binaq/media-server/proto/media/v1"

	"github.com/google/uuid"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

type Server struct {
	mediav1.UnimplementedMediaServiceServer
	CDNBaseURL    string
	SignalingHost string
	SigningSecret []byte
	Rooms         *webrtc.RoomManager
}

func (s *Server) GetPlaybackUrl(ctx context.Context, req *mediav1.PlaybackRequest) (*mediav1.PlaybackResponse, error) {
	if req.GetCtx() == nil || req.GetMediaId() == "" {
		return nil, status.Error(codes.InvalidArgument, "ctx and media_id are required")
	}

	expiresAt := time.Now().Add(2 * time.Hour).Unix()
	tenantID := req.GetCtx().GetTenantId()
	mediaID := req.GetMediaId()

	sig := s.signResource(fmt.Sprintf("%s:%s:%d", tenantID, mediaID, expiresAt))

	return &mediav1.PlaybackResponse{
		HlsManifestUrl:  fmt.Sprintf("%s/%s/%s/master.m3u8?exp=%d&sig=%s", s.CDNBaseURL, tenantID, mediaID, expiresAt, sig),
		DashManifestUrl: fmt.Sprintf("%s/%s/%s/manifest.mpd?exp=%d&sig=%s", s.CDNBaseURL, tenantID, mediaID, expiresAt, sig),
		ExpiresAtUnix:   expiresAt,
		DurationSeconds: 1800, // Fetch from Media DB metadata in production
	}, nil
}

func (s *Server) CreateLiveSession(ctx context.Context, req *mediav1.LiveSessionRequest) (*mediav1.LiveSessionResponse, error) {
	if req.GetCtx() == nil || req.GetCourseId() == "" {
		return nil, status.Error(codes.InvalidArgument, "ctx and course_id are required")
	}

	sessionID := uuid.NewString()
	tenantID := req.GetCtx().GetTenantId()
	userID := req.GetCtx().GetUserId()

	s.Rooms.CreateRoom(sessionID, tenantID, req.GetCourseId())
	joinToken := s.signResource(fmt.Sprintf("%s:%s:%s", sessionID, tenantID, userID))

	return &mediav1.LiveSessionResponse{
		SessionId:          sessionID,
		WebrtcSignalingUrl: fmt.Sprintf("%s/ws/live?session_id=%s&user_id=%s", s.SignalingHost, sessionID, userID),
		JoinToken:          joinToken,
	}, nil
}

func (s *Server) signResource(payload string) string {
	mac := hmac.New(sha256.New, s.SigningSecret)
	mac.Write([]byte(payload))
	return hex.EncodeToString(mac.Sum(nil))
}
