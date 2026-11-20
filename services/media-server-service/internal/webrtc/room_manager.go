package webrtc

import (
	"encoding/json"
	"log"
	"net"
	"net/http"
	"sync"
	"fmt"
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

type Room struct {
	ID           string
	CourseID     string
	TenantID     string
	Peers        map[string]*PeerSession
	Broadcasters map[string]*BroadcasterInfo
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
	Type         string                     `json:"type"` // "offer", "answer", "candidate", "chat", "peers", "peer-left"
	UserID       string                     `json:"userId,omitempty"`
	Username     string                     `json:"username,omitempty"`
	Text         string                     `json:"text,omitempty"`
	Timestamp    string                     `json:"timestamp,omitempty"`
	Participants map[string]string          `json:"participants,omitempty"`
	SDP          *webrtc.SessionDescription `json:"sdp,omitempty"`
	Candidate    *webrtc.ICECandidateInit   `json:"candidate,omitempty"`
}

func NewRoomManager() *RoomManager {
	settingEngine := webrtc.SettingEngine{}
	_ = settingEngine.SetICEAddressRewriteRules(webrtc.ICEAddressRewriteRule{
		External:        []string{"127.0.0.1"},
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

	pc, err := rm.api.NewPeerConnection(webrtc.Configuration{})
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



// package webrtc
// 
// import (
// 	"encoding/json"
// 	"fmt"
// 	"io"
// 	"log"
// 	"net/http"
// 	"strings"
// 	"sync"
// 	"time"
// 
// 	"github.com/gorilla/websocket"
// 	"github.com/pion/rtcp"
// 	"github.com/pion/webrtc/v4"
// 
// 	"binaq/media-server/internal/auth"
// )
// 
// var upgrader = websocket.Upgrader{
// 	CheckOrigin: func(r *http.Request) bool { return true },
// }
// 
// type SignalMessage struct {
// 	Type         string                     `json:"type"`
// 	UserID       string                     `json:"userId,omitempty"`
// 	Username     string                     `json:"username,omitempty"`
// 	Text         string                     `json:"text,omitempty"`
// 	Timestamp    string                     `json:"timestamp,omitempty"`
// 	Participants map[string]string          `json:"participants,omitempty"`
// 	SDP          *webrtc.SessionDescription `json:"sdp,omitempty"`
// 	Candidate    *webrtc.ICECandidateInit   `json:"candidate,omitempty"`
// }
// 
// type Peer struct {
// 	UserID   string
// 	Username string
// 	PC       *webrtc.PeerConnection
// 	WS       *websocket.Conn
// 	writeMu  sync.Mutex
// }
// 
// func (p *Peer) SendJSON(msg SignalMessage) {
// 	p.writeMu.Lock()
// 	defer p.writeMu.Unlock()
// 	_ = p.WS.WriteJSON(msg)
// }
// 
// type Room struct {
// 	ID           string
// 	mu           sync.RWMutex
// 	Peers        map[string]*Peer
// 	Participants map[string]string
// 	Tracks       map[string]*webrtc.TrackLocalStaticRTP
// 	SourcePCs    map[string]*webrtc.PeerConnection
// 	SourceSSRCs  map[string]webrtc.SSRC
// }
// 
// func NewRoom(id string) *Room {
// 	return &Room{
// 		ID:           id,
// 		Peers:        make(map[string]*Peer),
// 		Participants: make(map[string]string),
// 		Tracks:       make(map[string]*webrtc.TrackLocalStaticRTP),
// 		SourcePCs:    make(map[string]*webrtc.PeerConnection),
// 		SourceSSRCs:  make(map[string]webrtc.SSRC),
// 	}
// }
// 
// func (r *Room) BroadcastJSON(msg SignalMessage) {
// 	r.mu.RLock()
// 	peers := make([]*Peer, 0, len(r.Peers))
// 	for _, p := range r.Peers {
// 		peers = append(peers, p)
// 	}
// 	r.mu.RUnlock()
// 
// 	for _, p := range peers {
// 		p.SendJSON(msg)
// 	}
// }
// 
// func (r *Room) BroadcastParticipants() {
// 	r.mu.RLock()
// 	snapshot := make(map[string]string, len(r.Participants))
// 	for k, v := range r.Participants {
// 		snapshot[k] = v
// 	}
// 	r.mu.RUnlock()
// 
// 	r.BroadcastJSON(SignalMessage{
// 		Type:         "peers",
// 		Participants: snapshot,
// 	})
// }
// 
// func (r *Room) RequestAllKeyframes() {
// 	r.mu.RLock()
// 	type target struct {
// 		pc   *webrtc.PeerConnection
// 		ssrc webrtc.SSRC
// 	}
// 	targets := make([]target, 0, len(r.SourceSSRCs))
// 	for key, ssrc := range r.SourceSSRCs {
// 		if pc, ok := r.SourcePCs[key]; ok && pc != nil {
// 			targets = append(targets, target{pc: pc, ssrc: ssrc})
// 		}
// 	}
// 	r.mu.RUnlock()
// 
// 	for _, t := range targets {
// 		_ = t.pc.WriteRTCP([]rtcp.Packet{
// 			&rtcp.PictureLossIndication{MediaSSRC: uint32(t.ssrc)},
// 		})
// 	}
// }
// 
// func (r *Room) SyncTracksToAllPeers() {
// 	r.mu.RLock()
// 	peers := make([]*Peer, 0, len(r.Peers))
// 	for _, p := range r.Peers {
// 		peers = append(peers, p)
// 	}
// 	tracks := make(map[string]*webrtc.TrackLocalStaticRTP, len(r.Tracks))
// 	for k, tr := range r.Tracks {
// 		tracks[k] = tr
// 	}
// 	r.mu.RUnlock()
// 
// 	for _, p := range peers {
// 		if p.PC.SignalingState() != webrtc.SignalingStateStable {
// 			continue
// 		}
// 
// 		existingTrackIDs := make(map[string]bool)
// 		for _, sender := range p.PC.GetSenders() {
// 			if sender.Track() != nil {
// 				existingTrackIDs[sender.Track().ID()] = true
// 			}
// 		}
// 
// 		changed := false
// 		for key, localTrack := range tracks {
// 			// Do not echo a user's own track back to themselves
// 			if strings.HasPrefix(key, p.UserID+"_") {
// 				continue
// 			}
// 			if !existingTrackIDs[localTrack.ID()] {
// 				if _, err := p.PC.AddTrack(localTrack); err == nil {
// 					changed = true
// 				}
// 			}
// 		}
// 
// 		if changed {
// 			offer, err := p.PC.CreateOffer(nil)
// 			if err != nil {
// 				continue
// 			}
// 			if err := p.PC.SetLocalDescription(offer); err != nil {
// 				continue
// 			}
// 			p.SendJSON(SignalMessage{
// 				Type: "offer",
// 				SDP:  &offer,
// 			})
// 		}
// 	}
// }
// 
// type RoomManager struct {
// 	mu       sync.RWMutex
// 	rooms    map[string]*Room
// 	Verifier *auth.Verifier
// }
// 
// func NewRoomManager() *RoomManager {
// 	return &RoomManager{
// 		rooms: make(map[string]*Room),
// 	}
// }
// 
// func (rm *RoomManager) getOrCreateRoom(sessionID string) *Room {
// 	rm.mu.Lock()
// 	defer rm.mu.Unlock()
// 	room, ok := rm.rooms[sessionID]
// 	if !ok {
// 		room = NewRoom(sessionID)
// 		rm.rooms[sessionID] = room
// 	}
// 	return room
// }
// 
// func (rm *RoomManager) CreateRoom(sessionID, tenantID, courseID string) *Room {
// 	return rm.getOrCreateRoom(sessionID)
// }
// 
// func (rm *RoomManager) HandleSignalingWS(w http.ResponseWriter, r *http.Request) {
// 	sessionID := r.URL.Query().Get("session_id")
// 	if sessionID == "" {
// 		sessionID = "room-101"
// 	}
// 
// 	claims, err := rm.Verifier.VerifyRequest(r)
// 	if err != nil {
// 		http.Error(w, "Unauthorized: "+err.Error(), http.StatusUnauthorized)
// 		return
// 	}
// 
// 	userID := claims.UserID
// 	username := claims.Username
// 	if username == "" {
// 		username = userID
// 	}
// 	isModerator := claims.HasRole("INSTRUCTOR") || claims.HasRole("ADMIN") || claims.HasRole("ADMINISTRATION")
// 
// 	wsConn, err := upgrader.Upgrade(w, r, nil)
// 	if err != nil {
// 		log.Printf("WebSocket upgrade failed: %v", err)
// 		return
// 	}
// 
// 	pc, err := webrtc.NewPeerConnection(webrtc.Configuration{})
// 	if err != nil {
// 		_ = wsConn.Close()
// 		return
// 	}
// 
// 	peer := &Peer{
// 		UserID:   userID,
// 		Username: username,
// 		PC:       pc,
// 		WS:       wsConn,
// 	}
// 
// 	room := rm.getOrCreateRoom(sessionID)
// 	room.mu.Lock()
// 	room.Peers[userID] = peer
// 	room.Participants[userID] = username
// 	room.mu.Unlock()
// 
// 	room.BroadcastParticipants()
// 
// 	defer func() {
// 		room.mu.Lock()
// 		delete(room.Peers, userID)
// 		delete(room.Participants, userID)
// 
// 		var departedTracks []*webrtc.TrackLocalStaticRTP
// 		for key, tr := range room.Tracks {
// 			if strings.HasPrefix(key, userID+"_") {
// 				departedTracks = append(departedTracks, tr)
// 				delete(room.Tracks, key)
// 				delete(room.SourcePCs, key)
// 				delete(room.SourceSSRCs, key)
// 			}
// 		}
// 
// 		for _, other := range room.Peers {
// 			for _, sender := range other.PC.GetSenders() {
// 				if sender.Track() == nil {
// 					continue
// 				}
// 				for _, dep := range departedTracks {
// 					if sender.Track().ID() == dep.ID() {
// 						_ = other.PC.RemoveTrack(sender)
// 					}
// 				}
// 			}
// 		}
// 		room.mu.Unlock()
// 
// 		room.BroadcastParticipants()
// 		room.BroadcastJSON(SignalMessage{Type: "peer-left", UserID: userID})
// 		room.SyncTracksToAllPeers()
// 		_ = pc.Close()
// 		_ = wsConn.Close()
// 	}()
// 
// 	pc.OnICECandidate(func(c *webrtc.ICECandidate) {
// 		if c == nil {
// 			return
// 		}
// 		init := c.ToJSON()
// 		peer.SendJSON(SignalMessage{
// 			Type:      "candidate",
// 			Candidate: &init,
// 		})
// 	})
// 
// 	pc.OnTrack(func(remoteTrack *webrtc.TrackRemote, receiver *webrtc.RTPReceiver) {
// 		kindStr := remoteTrack.Kind().String()
// 		trackKey := fmt.Sprintf("%s_%s", userID, kindStr)
// 		trackID := fmt.Sprintf("%s_%s_%d", userID, kindStr, time.Now().UnixNano())
// 
// 		localTrack, err := webrtc.NewTrackLocalStaticRTP(
// 			remoteTrack.Codec().RTPCodecCapability,
// 			trackID,
// 			userID, // Stream ID equals publisher's userID
// 		)
// 		if err != nil {
// 			log.Printf("Failed to create local RTP track: %v", err)
// 			return
// 		}
// 
// 		room.mu.Lock()
// 		if oldTrack, exists := room.Tracks[trackKey]; exists {
// 			for _, other := range room.Peers {
// 				if other.UserID == userID {
// 					continue
// 				}
// 				for _, sender := range other.PC.GetSenders() {
// 					if sender.Track() != nil && sender.Track().ID() == oldTrack.ID() {
// 						_ = other.PC.RemoveTrack(sender)
// 					}
// 				}
// 			}
// 		}
// 		room.Tracks[trackKey] = localTrack
// 		room.SourcePCs[trackKey] = pc
// 		room.SourceSSRCs[trackKey] = remoteTrack.SSRC()
// 		room.mu.Unlock()
// 
// 		room.SyncTracksToAllPeers()
// 		room.RequestAllKeyframes()
// 
// 		buf := make([]byte, 1500)
// 		for {
// 			n, _, readErr := remoteTrack.Read(buf)
// 			if readErr != nil {
// 				if readErr != io.EOF {
// 					log.Printf("RTP read closed for %s: %v", trackKey, readErr)
// 				}
// 				return
// 			}
// 			if _, writeErr := localTrack.Write(buf[:n]); writeErr != nil {
// 				return
// 			}
// 		}
// 	})
// 
// 	// Sync any already-active speakers in the room to this newly joined peer
// 	go func() {
// 		time.Sleep(250 * time.Millisecond)
// 		room.SyncTracksToAllPeers()
// 		room.RequestAllKeyframes()
// 	}()
// 
// 	for {
// 		_, raw, err := wsConn.ReadMessage()
// 		if err != nil {
// 			break
// 		}
// 
// 		var msg SignalMessage
// 		if err := json.Unmarshal(raw, &msg); err != nil {
// 			continue
// 		}
// 
// 		switch msg.Type {
// 		case "offer":
// 			if msg.SDP == nil {
// 				continue
// 			}
// 			if err := pc.SetRemoteDescription(*msg.SDP); err != nil {
// 				log.Printf("SetRemoteDescription error: %v", err)
// 				continue
// 			}
// 			answer, err := pc.CreateAnswer(nil)
// 			if err != nil {
// 				continue
// 			}
// 			if err := pc.SetLocalDescription(answer); err != nil {
// 				continue
// 			}
// 			peer.SendJSON(SignalMessage{
// 				Type: "answer",
// 				SDP:  &answer,
// 			})
// 			room.SyncTracksToAllPeers()
// 
// 		case "answer":
// 			if msg.SDP != nil {
// 				_ = pc.SetRemoteDescription(*msg.SDP)
// 			}
// 
// 		case "candidate":
// 			if msg.Candidate != nil {
// 				_ = pc.AddICECandidate(*msg.Candidate)
// 			}
// 
// 		case "chat":
// 			if strings.TrimSpace(msg.Text) == "" {
// 				continue
// 			}
// 			room.BroadcastJSON(SignalMessage{
// 				Type:      "chat",
// 				UserID:    userID,
// 				Username:  username,
// 				Text:      strings.TrimSpace(msg.Text),
// 				Timestamp: time.Now().Format("15:04"),
// 			})
// 
// 		case "mute-peer":
// 			if !isModerator || msg.UserID == "" {
// 				continue
// 			}
// 			room.mu.RLock()
// 			target, ok := room.Peers[msg.UserID]
// 			room.mu.RUnlock()
// 			if ok {
// 				target.SendJSON(SignalMessage{
// 					Type:   "force-mute",
// 					UserID: userID,
// 				})
// 			}
// 
// 		case "camera-off", "camera-on", "screen-share-started", "screen-share-stopped":
// 			relay := SignalMessage{
// 				Type:     msg.Type,
// 				UserID:   userID,
// 				Username: username,
// 			}
// 			room.mu.RLock()
// 			for peerID, p := range room.Peers {
// 				if peerID != userID {
// 					p.SendJSON(relay)
// 				}
// 			}
// 			room.mu.RUnlock()
// 			if msg.Type == "camera-on" || msg.Type == "screen-share-started" {
// 				room.RequestAllKeyframes()
// 			}
// 
// 		case "request-keyframe":
// 			room.RequestAllKeyframes()
// 		}
// 	}
// }
