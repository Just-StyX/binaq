package webrtc

import (
	"crypto/hmac"
	"crypto/sha1"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/gorilla/websocket"
	"github.com/pion/rtcp"
	"github.com/pion/webrtc/v4"

	"binaq/media-server/internal/auth"
)

type PeerSession struct {
	UserID     string
	Username   string
	PC         *webrtc.PeerConnection
	Conn       *websocket.Conn
	mu         sync.Mutex
	needsOffer bool
}

func (ps *PeerSession) SendJSON(v any) {
	ps.mu.Lock()
	defer ps.mu.Unlock()
	if raw, err := json.Marshal(v); err == nil {
		_ = ps.Conn.WriteMessage(websocket.TextMessage, raw)
	}
}

type BroadcasterInfo struct {
	UserID    string
	Username  string
	PC        *webrtc.PeerConnection
	VideoSSRC uint32
	Tracks    []*webrtc.TrackLocalStaticRTP
}

// type Room struct {
// 	ID           string
// 	CourseID     string
// 	TenantID     string
// 	Peers        map[string]*PeerSession
// 	Broadcasters map[string]*BroadcasterInfo
// 	mu           sync.RWMutex
// }

type Room struct {
	ID           string
	CourseID     string
	TenantID     string
	Peers        map[string]*PeerSession
	Broadcasters map[string]*BroadcasterInfo
	Whiteboard   []json.RawMessage
	mu           sync.RWMutex
}

func (r *Room) RequestAllKeyframes() {
	r.mu.RLock()
	defer r.mu.RUnlock()

	for _, bc := range r.Broadcasters {
		if bc.PC != nil && bc.VideoSSRC != 0 {
			_ = bc.PC.WriteRTCP([]rtcp.Packet{
				&rtcp.PictureLossIndication{MediaSSRC: bc.VideoSSRC},
			})
		}
	}
}

type RoomManager struct {
	rooms    map[string]*Room
	mu       sync.RWMutex
	upgrader websocket.Upgrader
	api      *webrtc.API
	Verifier *auth.Verifier
}

type SignalMessage struct {
	Type         string                     `json:"type"` // "offer", "answer", "candidate", "chat", "peers", "peer-left", "ice-config", "wb-stroke", "wb-clear", "wb-sync", "wb-toggle"
	UserID       string                     `json:"userId,omitempty"`
	Username     string                     `json:"username,omitempty"`
	Text         string                     `json:"text,omitempty"`
	Timestamp    string                     `json:"timestamp,omitempty"`
	Participants map[string]string          `json:"participants,omitempty"`
	ICEServers   []webrtc.ICEServer         `json:"iceServers,omitempty"`
	SDP          *webrtc.SessionDescription `json:"sdp,omitempty"`
	Candidate    *webrtc.ICECandidateInit   `json:"candidate,omitempty"`
	Stroke       json.RawMessage            `json:"stroke,omitempty"`
	Strokes      []json.RawMessage          `json:"strokes,omitempty"`
	StrokeID     string                     `json:"strokeId,omitempty"`
	Active       bool                       `json:"active,omitempty"`
}

func NewRoomManager() *RoomManager {
	externalIP := strings.TrimSpace(os.Getenv("WEBRTC_PUBLIC_IP"))
	if externalIP == "" {
		externalIP = "127.0.0.1"
	}

	settingEngine := webrtc.SettingEngine{}
	_ = settingEngine.SetICEAddressRewriteRules(webrtc.ICEAddressRewriteRule{
		External:        []string{externalIP},
		AsCandidateType: webrtc.ICECandidateTypeHost,
		Mode:            webrtc.ICEAddressRewriteReplace,
	})

	if udpListener, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4zero, Port: 8443}); err == nil {
		settingEngine.SetICEUDPMux(webrtc.NewICEUDPMux(nil, udpListener))
		log.Println("Pion ICE UDP mux listening on :8443")
	} else {
		log.Printf("Warning: failed to bind ICE UDP mux on :8443: %v", err)
	}

	if tcpListener, err := net.ListenTCP("tcp4", &net.TCPAddr{IP: net.IPv4zero, Port: 8443}); err == nil {
		settingEngine.SetICETCPMux(webrtc.NewICETCPMux(nil, tcpListener, 8))
		settingEngine.SetNetworkTypes([]webrtc.NetworkType{
			webrtc.NetworkTypeUDP4,
			webrtc.NetworkTypeTCP4,
		})
		log.Println("Pion ICE TCP mux listening on :8443")
	} else {
		log.Printf("Warning: failed to bind ICE TCP mux on :8443: %v", err)
	}

	return &RoomManager{
		rooms: make(map[string]*Room),
		upgrader: websocket.Upgrader{
			CheckOrigin: func(r *http.Request) bool { return true },
		},
		api: webrtc.NewAPI(webrtc.WithSettingEngine(settingEngine)),
	}
}

func (rm *RoomManager) CreateRoom(sessionID, tenantID, courseID string) *Room {
	rm.mu.Lock()
	defer rm.mu.Unlock()

	if existing, ok := rm.rooms[sessionID]; ok {
		return existing
	}

	room := &Room{
		ID:           sessionID,
		CourseID:     courseID,
		TenantID:     tenantID,
		Peers:        make(map[string]*PeerSession),
		Broadcasters: make(map[string]*BroadcasterInfo),
	}
	rm.rooms[sessionID] = room
	return room
}

func (ps *PeerSession) TriggerRenegotiation() {
	ps.mu.Lock()
	defer ps.mu.Unlock()

	if ps.PC == nil || ps.PC.ConnectionState() == webrtc.PeerConnectionStateClosed {
		return
	}
	if ps.PC.SignalingState() != webrtc.SignalingStateStable {
		ps.needsOffer = true
		return
	}

	ps.needsOffer = false
	offer, err := ps.PC.CreateOffer(nil)
	if err != nil {
		return
	}
	if err := ps.PC.SetLocalDescription(offer); err != nil {
		return
	}
	if raw, err := json.Marshal(SignalMessage{Type: "offer", SDP: &offer}); err == nil {
		_ = ps.Conn.WriteMessage(websocket.TextMessage, raw)
	}
}

func (rm *RoomManager) GetOrCreateRoom(sessionID string) *Room {
	rm.mu.RLock()
	room, exists := rm.rooms[sessionID]
	rm.mu.RUnlock()
	if exists {
		return room
	}
	return rm.CreateRoom(sessionID, "default", "default")
}

func (rm *RoomManager) broadcastParticipants(room *Room) {
	room.mu.RLock()
	participants := make(map[string]string, len(room.Peers))
	peers := make([]*PeerSession, 0, len(room.Peers))
	for id, p := range room.Peers {
		participants[id] = p.Username
		peers = append(peers, p)
	}
	room.mu.RUnlock()

	msg := SignalMessage{
		Type:         "peers",
		Participants: participants,
	}
	for _, p := range peers {
		p.SendJSON(msg)
	}
}

func (ps *PeerSession) FlushPendingOffer() {
	ps.mu.Lock()
	pending := ps.needsOffer
	ps.mu.Unlock()
	if pending {
		ps.TriggerRenegotiation()
	}
}

func buildICEServers(userID string) []webrtc.ICEServer {
	servers := []webrtc.ICEServer{
		{URLs: []string{"stun:stun.l.google.com:19302"}},
	}

	turnURL := strings.TrimSpace(os.Getenv("TURN_SERVER_URL"))
	turnSecret := strings.TrimSpace(os.Getenv("TURN_AUTH_SECRET"))
	if turnURL != "" && turnSecret != "" {
		expiry := time.Now().Add(12 * time.Hour).Unix()
		username := fmt.Sprintf("%d:%s", expiry, userID)

		mac := hmac.New(sha1.New, []byte(turnSecret))
		mac.Write([]byte(username))
		credential := base64.StdEncoding.EncodeToString(mac.Sum(nil))

		urls := []string{turnURL}
		if strings.HasPrefix(turnURL, "turns:") {
			plainTurn := strings.Replace(turnURL, "turns:", "turn:", 1)
			plainTurn = strings.Replace(plainTurn, ":5349", ":3478", 1)
			plainTurn = strings.Replace(plainTurn, "?transport=tcp", "?transport=udp", 1)
			urls = append(urls, plainTurn)
		}

		servers = append(servers, webrtc.ICEServer{
			URLs:       urls,
			Username:   username,
			Credential: credential,
		})
	}
	return servers
}

func (rm *RoomManager) HandleSignalingWS(w http.ResponseWriter, r *http.Request) {
	if rm.Verifier == nil {
		http.Error(w, "Auth verifier not configured", http.StatusInternalServerError)
		return
	}

	claims, err := rm.Verifier.VerifyRequest(r)
	if err != nil {
		log.Printf("Rejected unauthenticated WebSocket connection: %v", err)
		http.Error(w, "Unauthorized", http.StatusUnauthorized)
		return
	}

	sessionID := r.URL.Query().Get("session_id")
	if sessionID == "" {
		sessionID = "room-101"
	}

	userID := claims.UserID
	username := claims.Username
	if username == "" {
		username = "Learner"
	}
	streamID := fmt.Sprintf("%s_%d", userID, time.Now().UnixNano())
	isModerator := claims.HasRole("INSTRUCTOR") || claims.HasRole("ADMIN") || claims.HasRole("ADMINISTRATION")

	room := rm.GetOrCreateRoom(sessionID)

	conn, err := rm.upgrader.Upgrade(w, r, nil)
	if err != nil {
		log.Printf("WebSocket upgrade failed: %v", err)
		return
	}
	defer conn.Close()

	iceServers := buildICEServers(userID)
	pc, err := rm.api.NewPeerConnection(webrtc.Configuration{
		ICEServers: iceServers,
	})
	if err != nil {
		log.Printf("Failed to create PeerConnection: %v", err)
		return
	}
	defer pc.Close()

	pc.OnICEConnectionStateChange(func(state webrtc.ICEConnectionState) {
		log.Printf("Peer %s (%s) ICE state: %s", username, userID, state.String())
	})

	session := &PeerSession{
		UserID:   userID,
		Username: username,
		PC:       pc,
		Conn:     conn,
	}
	session.SendJSON(SignalMessage{
		Type:       "ice-config",
		ICEServers: iceServers,
	})

	room.mu.RLock()
	if len(room.Whiteboard) > 0 {
		wbCopy := append([]json.RawMessage(nil), room.Whiteboard...)
		session.SendJSON(SignalMessage{
			Type:    "wb-sync",
			Strokes: wbCopy,
			Active:  true,
		})
	}
	room.mu.RUnlock()

	pingDone := make(chan struct{})
	defer close(pingDone)
	go rm.startKeepAlive(session, pingDone)

	existingTracks := rm.registerPeerAndAttachTracks(room, session)
	defer rm.unregisterPeer(room, userID)

	pc.OnTrack(func(remoteTrack *webrtc.TrackRemote, _ *webrtc.RTPReceiver) {
		rm.handleRemoteTrack(room, session, streamID, remoteTrack)
	})

	pc.OnICECandidate(func(c *webrtc.ICECandidate) {
		if c != nil {
			candidateInit := c.ToJSON()
			session.SendJSON(SignalMessage{Type: "candidate", Candidate: &candidateInit})
		}
	})

	rm.readSignalingLoop(room, session, isModerator, len(existingTracks) > 0)
}

func (rm *RoomManager) startKeepAlive(session *PeerSession, done <-chan struct{}) {
	ticker := time.NewTicker(25 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-done:
			return
		case <-ticker.C:
			session.mu.Lock()
			_ = session.Conn.WriteMessage(websocket.PingMessage, nil)
			session.mu.Unlock()
		}
	}
}

func (rm *RoomManager) registerPeerAndAttachTracks(room *Room, session *PeerSession) []*webrtc.TrackLocalStaticRTP {
	room.mu.Lock()
	room.Peers[session.UserID] = session
	var existingTracks []*webrtc.TrackLocalStaticRTP
	for bcID, bc := range room.Broadcasters {
		if bcID != session.UserID {
			existingTracks = append(existingTracks, bc.Tracks...)
		}
	}
	room.mu.Unlock()

	for _, track := range existingTracks {
		_, _ = session.PC.AddTrack(track)
	}

	rm.broadcastParticipants(room)
	return existingTracks
}

func (rm *RoomManager) unregisterPeer(room *Room, userID string) {
	room.mu.Lock()
	delete(room.Peers, userID)
	_, wasBroadcaster := room.Broadcasters[userID]
	delete(room.Broadcasters, userID)
	peers := make([]*PeerSession, 0, len(room.Peers))
	for _, p := range room.Peers {
		if p != nil {
			peers = append(peers, p)
		}
	}
	room.mu.Unlock()

	if wasBroadcaster {
		leftMsg := SignalMessage{Type: "peer-left", UserID: userID}
		for _, p := range peers {
			p.SendJSON(leftMsg)
		}
	}
	rm.broadcastParticipants(room)
}

func (rm *RoomManager) handleRemoteTrack(
	room *Room,
	publisher *PeerSession,
	streamID string,
	remoteTrack *webrtc.TrackRemote,
) {
	userID := publisher.UserID
	username := publisher.Username
	log.Printf("Room %s: %s (%s) publishing %s", room.ID, username, userID, remoteTrack.Kind())

	trackID := fmt.Sprintf("%s-%s-%d", userID, remoteTrack.Kind(), time.Now().UnixNano())
	localTrack, err := webrtc.NewTrackLocalStaticRTP(
		remoteTrack.Codec().RTPCodecCapability,
		trackID,
		streamID,
	)
	if err != nil {
		return
	}

	room.mu.Lock()
	bc, exists := room.Broadcasters[userID]
	if !exists {
		bc = &BroadcasterInfo{
			UserID:   userID,
			Username: username,
			PC:       publisher.PC,
		}
		room.Broadcasters[userID] = bc
	}
	if remoteTrack.Kind() == webrtc.RTPCodecTypeVideo {
		bc.VideoSSRC = uint32(remoteTrack.SSRC())
	}
	bc.Tracks = append(bc.Tracks, localTrack)

	var targetPeers []*PeerSession
	for peerID, peer := range room.Peers {
		if peerID != userID {
			_, _ = peer.PC.AddTrack(localTrack)
			targetPeers = append(targetPeers, peer)
		}
	}
	room.mu.Unlock()

	for _, peer := range targetPeers {
		peer.TriggerRenegotiation()
	}
	go func() {
		time.Sleep(350 * time.Millisecond)
		room.RequestAllKeyframes()
	}()

	buf := make([]byte, 1500)
	for {
		n, _, readErr := remoteTrack.Read(buf)
		if readErr != nil {
			return
		}
		if _, writeErr := localTrack.Write(buf[:n]); writeErr != nil {
			return
		}
	}
}

func (rm *RoomManager) readSignalingLoop(
	room *Room,
	session *PeerSession,
	isModerator bool,
	hasExistingTracks bool,
) {
	pc := session.PC
	userID := session.UserID
	username := session.Username

	for {
		_, raw, err := session.Conn.ReadMessage()
		if err != nil {
			break
		}

		var msg SignalMessage
		if err := json.Unmarshal(raw, &msg); err != nil {
			continue
		}

		switch msg.Type {
		case "wb-stroke":
			if len(msg.Stroke) == 0 {
				continue
			}
			relayMsg := SignalMessage{
				Type:     "wb-stroke",
				UserID:   userID,
				Username: username,
				Stroke:   msg.Stroke,
			}
			room.mu.Lock()
			if len(room.Whiteboard) < 5000 {
				room.Whiteboard = append(room.Whiteboard, msg.Stroke)
			}
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.Unlock()

		case "wb-clear":
			if !isModerator {
				continue
			}
			relayMsg := SignalMessage{
				Type:   "wb-clear",
				UserID: userID,
			}
			room.mu.Lock()
			room.Whiteboard = nil
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.Unlock()

		case "wb-undo":
			if msg.StrokeID == "" {
				continue
			}
			relayMsg := SignalMessage{
				Type:     "wb-undo",
				UserID:   userID,
				StrokeID: msg.StrokeID,
			}
			room.mu.Lock()
			for i := len(room.Whiteboard) - 1; i >= 0; i-- {
				var meta struct {
					ID string `json:"id"`
				}
				if json.Unmarshal(room.Whiteboard[i], &meta) == nil && meta.ID == msg.StrokeID {
					room.Whiteboard = append(room.Whiteboard[:i], room.Whiteboard[i+1:]...)
					break
				}
			}
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.Unlock()

		case "wb-redo":
			if len(msg.Stroke) == 0 {
				continue
			}
			relayMsg := SignalMessage{
				Type:   "wb-redo",
				UserID: userID,
				Stroke: msg.Stroke,
			}
			room.mu.Lock()
			if len(room.Whiteboard) < 5000 {
				room.Whiteboard = append(room.Whiteboard, msg.Stroke)
			}
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.Unlock()

		case "wb-toggle":
			if !isModerator {
				continue
			}
			relayMsg := SignalMessage{
				Type:     "wb-toggle",
				UserID:   userID,
				Username: username,
				Active:   msg.Active,
			}
			room.mu.RLock()
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.RUnlock()

		case "offer":
			if msg.SDP == nil {
				continue
			}
			_ = pc.SetRemoteDescription(*msg.SDP)
			answer, err := pc.CreateAnswer(nil)
			if err == nil {
				_ = pc.SetLocalDescription(answer)
				session.SendJSON(SignalMessage{Type: "answer", SDP: &answer})
				if hasExistingTracks {
					room.RequestAllKeyframes()
				}
				session.FlushPendingOffer()
			}

		case "answer":
			if msg.SDP != nil {
				_ = pc.SetRemoteDescription(*msg.SDP)
				room.RequestAllKeyframes()
				session.FlushPendingOffer()
			}

		case "candidate":
			if msg.Candidate != nil {
				_ = pc.AddICECandidate(*msg.Candidate)
			}

		case "mute-peer":
			if !isModerator || msg.UserID == "" {
				continue
			}
			room.mu.RLock()
			target, ok := room.Peers[msg.UserID]
			room.mu.RUnlock()
			if ok {
				target.SendJSON(SignalMessage{Type: "force-mute", UserID: userID})
			}

		case "camera-off", "camera-on", "screen-share-started", "screen-share-stopped":
			relayMsg := SignalMessage{
				Type:     msg.Type,
				UserID:   userID,
				Username: username,
			}
			room.mu.RLock()
			for peerID, p := range room.Peers {
				if peerID != userID {
					p.SendJSON(relayMsg)
				}
			}
			room.mu.RUnlock()
			if msg.Type == "camera-on" || msg.Type == "screen-share-started" {
				room.RequestAllKeyframes()
			}

		case "request-keyframe":
			room.RequestAllKeyframes()

		case "chat":
			if msg.Text == "" {
				continue
			}
			chatMsg := SignalMessage{
				Type:      "chat",
				UserID:    userID,
				Username:  username,
				Text:      msg.Text,
				Timestamp: time.Now().Format("15:04"),
			}
			room.mu.RLock()
			for _, p := range room.Peers {
				p.SendJSON(chatMsg)
			}
			room.mu.RUnlock()
		}
	}
}
