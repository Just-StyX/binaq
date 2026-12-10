import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, OnDestroy, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';

export interface SignalMessage {
  type:
    | 'offer'
    | 'answer'
    | 'candidate'
    | 'chat'
    | 'peers'
    | 'peer-left'
    | 'ice-config'
    | 'error'
    | 'mute-peer'
    | 'force-mute'
    | 'camera-off'
    | 'camera-on'
    | 'screen-share-started'
    | 'screen-share-stopped'
    | 'request-keyframe';
  userId?: string;
  username?: string;
  text?: string;
  timestamp?: string;
  participants?: Record<string, string>;
  iceServers?: RTCIceServer[];
  sdp?: RTCSessionDescriptionInit;
  candidate?: RTCIceCandidateInit;
}

export interface SpeakerTile {
  userId: string;
  username: string;
  stream: MediaStream;
  isLocal: boolean;
  videoEnabled: boolean;
}

export interface ChatEntry {
  userId: string;
  username: string;
  text: string;
  timestamp: string;
}

@Component({
  selector: 'binaq-live-classroom-component',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  templateUrl: './live-classroom-component.html',
})
export class LiveClassroomComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  readonly sessionId = this.route.snapshot.paramMap.get('sessionId') ?? 'room-101';

  readonly connected = signal(false);
  readonly copiedLink = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly cameraOn = signal(false);
  readonly micOn = signal(false);
  readonly isScreenSharing = signal(false);
  readonly isRecording = signal(false);
  readonly activePresenterId = signal<string | null>(null);

  readonly speakers = signal<SpeakerTile[]>([]);
  readonly participantsMap = signal<Record<string, string>>({});
  readonly chatMessages = signal<ChatEntry[]>([]);
  chatDraft = '';

  readonly visibleSpeakers = computed(() =>
    this.speakers().filter((t) => t.videoEnabled && t.stream.getVideoTracks().length > 0),
  );

  readonly spotlightTile = computed(() => {
    const presenterId = this.activePresenterId();
    if (!presenterId) return null;
    return this.visibleSpeakers().find((t) => t.userId === presenterId) ?? null;
  });

  readonly stripTiles = computed(() => {
    const spotlight = this.spotlightTile();
    if (!spotlight) return this.visibleSpeakers();
    return this.visibleSpeakers().filter((t) => t.userId !== spotlight.userId);
  });

  readonly participantList = computed(() =>
    Object.entries(this.participantsMap()).map(([id, name]) => ({ id, name })),
  );

  private ws?: WebSocket;
  private pc?: RTCPeerConnection;
  private localStream?: MediaStream;
  private videoSender?: RTCRtpSender;
  private audioSender?: RTCRtpSender;
  private mediaRecorder?: MediaRecorder;
  private recordedChunks: Blob[] = [];
  private makingOffer = false;

  ngOnInit(): void {
    this.auth.ensureAuthenticated().subscribe(() => {
      this.connectToRoom();
    });
  }

  ngOnDestroy(): void {
    this.localStream?.getTracks().forEach((t) => t.stop());
    this.pc?.close();
    this.ws?.close();
  }

  copyInviteLink(): void {
    navigator.clipboard.writeText(window.location.href);
    this.copiedLink.set(true);
    setTimeout(() => this.copiedLink.set(false), 2500);
  }

  private upsertRemoteSpeaker(speakerId: string, stream: MediaStream): void {
    const username = this.participantsMap()[speakerId] || 'Participant';
    const tile: SpeakerTile = {
      userId: speakerId,
      username,
      stream,
      isLocal: false,
      videoEnabled: true,
    };

    this.speakers.update((list) => [...list.filter((t) => t.userId !== speakerId), tile]);
  }

  // private async connectToRoom(): Promise<void> {
  //   this.pc = new RTCPeerConnection({ iceServers: [] });

  //   this.pc.onicecandidate = (event) => {
  //     if (event.candidate) {
  //       this.sendSignal({ type: 'candidate', candidate: event.candidate.toJSON() });
  //     }
  //   };

  //   this.pc.oniceconnectionstatechange = () => {
  //     const state = this.pc?.iceConnectionState;
  //     if (state === 'failed') {
  //       this.errorMessage.set('WebRTC media connection failed (ICE check failed).');
  //     } else if (state === 'connected' || state === 'completed') {
  //       this.errorMessage.set(null);
  //     }
  //   };

  //   let initialOfferSent = false;
  //   const sendInitialOffer = async () => {
  //     if (initialOfferSent || !this.pc || !this.ws || this.ws.readyState !== WebSocket.OPEN) {
  //       return;
  //     }
  //     initialOfferSent = true;
  //     try {
  //       this.makingOffer = true;
  //       const offer = await this.pc.createOffer();
  //       await this.pc.setLocalDescription(offer);
  //       this.sendSignal({ type: 'offer', sdp: offer });
  //     } finally {
  //       this.makingOffer = false;
  //     }
  //   };

  //   this.pc.onnegotiationneeded = async () => {
  //     if (
  //       !initialOfferSent ||
  //       !this.pc ||
  //       !this.ws ||
  //       this.ws.readyState !== WebSocket.OPEN ||
  //       this.makingOffer
  //     ) {
  //       return;
  //     }
  //     try {
  //       this.makingOffer = true;
  //       const offer = await this.pc.createOffer();
  //       await this.pc.setLocalDescription(offer);
  //       this.sendSignal({ type: 'offer', sdp: offer });
  //     } finally {
  //       this.makingOffer = false;
  //     }
  //   };

  //   this.pc.addTransceiver('video', { direction: 'recvonly' });
  //   this.pc.addTransceiver('audio', { direction: 'recvonly' });

  //   this.pc.ontrack = (event) => {
  //     if (event.track.kind !== 'video') {
  //       return;
  //     }

  //     const remoteStream = event.streams?.[0] ?? new MediaStream([event.track]);
  //     const speakerId = remoteStream.id.split('_')[0];
  //     const myId = this.auth.userId();
  //     if (speakerId === myId) return;

  //     const speakerName = this.participantsMap()[speakerId] || 'Participant';

  //     this.speakers.update((list) => {
  //       const filtered = list.filter((t) => t.userId !== speakerId);
  //       return [
  //         ...filtered,
  //         {
  //           userId: speakerId,
  //           username: speakerName,
  //           stream: remoteStream,
  //           isLocal: false,
  //           videoEnabled: true,
  //         },
  //       ];
  //     });

  //     this.sendSignal({ type: 'request-keyframe' });
  //   };

  //   const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  //   const wsUrl = `${proto}//${window.location.host}/ws/live?session_id=${encodeURIComponent(this.sessionId)}`;
  //   this.ws = new WebSocket(wsUrl);

  //   this.ws.onopen = () => {
  //     this.connected.set(true);
  //     // Fallback if server doesn't emit ice-config within 600ms
  //     setTimeout(() => void sendInitialOffer(), 600);
  //   };

  //   this.ws.onclose = () => this.connected.set(false);

  //   this.ws.onmessage = async (event) => {
  //     const msg: SignalMessage = JSON.parse(event.data);

  //     if (msg.type === 'ice-config' && msg.iceServers && this.pc) {
  //       this.pc.setConfiguration({ iceServers: msg.iceServers });
  //       await sendInitialOffer();
  //     } else if (msg.type === 'offer' && msg.sdp && this.pc) {
  //       await this.pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
  //       const answer = await this.pc.createAnswer();
  //       await this.pc.setLocalDescription(answer);
  //       this.sendSignal({ type: 'answer', sdp: answer });
  //     } else if (msg.type === 'answer' && msg.sdp && this.pc) {
  //       await this.pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
  //     } else if (msg.type === 'candidate' && msg.candidate && this.pc) {
  //       await this.pc.addIceCandidate(new RTCIceCandidate(msg.candidate));
  //     } else if (msg.type === 'peers' && msg.participants) {
  //       this.participantsMap.set(msg.participants);
  //       this.speakers.update((list) =>
  //         list.map((t) => ({
  //           ...t,
  //           username: t.isLocal ? this.auth.username() : msg.participants![t.userId] || t.username,
  //         })),
  //       );
  //     } else if (msg.type === 'peer-left' && msg.userId) {
  //       this.speakers.update((list) => list.filter((t) => t.userId !== msg.userId));
  //       if (this.activePresenterId() === msg.userId) {
  //         this.activePresenterId.set(null);
  //       }
  //     } else if (msg.type === 'camera-off' && msg.userId) {
  //       this.speakers.update((list) =>
  //         list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: false } : t)),
  //       );
  //     } else if (msg.type === 'camera-on' && msg.userId) {
  //       this.speakers.update((list) =>
  //         list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: true } : t)),
  //       );
  //     } else if (msg.type === 'screen-share-started' && msg.userId) {
  //       this.activePresenterId.set(msg.userId);
  //       this.speakers.update((list) =>
  //         list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: true } : t)),
  //       );
  //     } else if (msg.type === 'screen-share-stopped' && msg.userId) {
  //       if (this.activePresenterId() === msg.userId) {
  //         this.activePresenterId.set(null);
  //       }
  //     } else if (msg.type === 'force-mute') {
  //       this.localStream?.getAudioTracks().forEach((t) => (t.enabled = false));
  //       this.micOn.set(false);
  //       this.errorMessage.set('Your microphone was muted by the instructor.');
  //     } else if (msg.type === 'chat' && msg.text) {
  //       this.chatMessages.update((msgs) => [
  //         ...msgs,
  //         {
  //           userId: msg.userId || '',
  //           username: msg.username || 'Learner',
  //           text: msg.text!,
  //           timestamp: msg.timestamp || '',
  //         },
  //       ]);
  //     } else if (msg.type === 'error' && msg.text) {
  //       this.errorMessage.set(msg.text);
  //     }
  //   };
  // }

  async toggleCamera(): Promise<void> {
    if (!this.pc) return;
    const localId = this.auth.userId() || 'local-me';

    if (this.cameraOn()) {
      this.localStream?.getVideoTracks().forEach((t) => t.stop());
      if (this.videoSender) {
        await this.videoSender.replaceTrack(null);
      }
      this.cameraOn.set(false);
      this.speakers.update((list) =>
        list.map((t) => (t.isLocal ? { ...t, videoEnabled: false } : t)),
      );
      this.sendSignal({ type: 'camera-off' });
      return;
    }

    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: true,
        audio: !this.audioSender,
      });
      const newVideoTrack = stream.getVideoTracks()[0];
      const newAudioTrack = stream.getAudioTracks()[0];

      if (this.videoSender && newVideoTrack) {
        await this.videoSender.replaceTrack(newVideoTrack);
      } else if (newVideoTrack) {
        this.videoSender = this.pc.addTrack(newVideoTrack, stream);
      }

      if (!this.audioSender && newAudioTrack) {
        this.audioSender = this.pc.addTrack(newAudioTrack, stream);
        this.micOn.set(true);
      }

      const previewStream = new MediaStream([newVideoTrack]);
      this.localStream = stream;
      this.cameraOn.set(true);

      this.speakers.update((list) => [
        {
          userId: localId,
          username: this.auth.username(),
          stream: previewStream,
          isLocal: true,
          videoEnabled: true,
        },
        ...list.filter((t) => !t.isLocal),
      ]);

      this.sendSignal({ type: 'camera-on' });
    } catch {
      this.errorMessage.set('Unable to access camera/microphone. Check browser permissions.');
    }
  }

  async toggleMic(): Promise<void> {
    if (!this.localStream || !this.audioSender) {
      try {
        const audioOnly = await navigator.mediaDevices.getUserMedia({ audio: true });
        const track = audioOnly.getAudioTracks()[0];
        if (track && this.pc) {
          this.audioSender = this.pc.addTrack(track, audioOnly);
          this.localStream = audioOnly;
          this.micOn.set(true);
        }
      } catch {
        this.errorMessage.set('Unable to access microphone.');
      }
      return;
    }
    const nextMic = !this.micOn();
    this.localStream.getAudioTracks().forEach((t) => (t.enabled = nextMic));
    this.micOn.set(nextMic);
  }

  async toggleScreenShare(): Promise<void> {
    if (!this.pc) return;
    const localId = this.auth.userId() || 'local-me';

    if (this.isScreenSharing()) {
      await this.stopScreenShare();
      return;
    }

    try {
      const screenStream = await navigator.mediaDevices.getDisplayMedia({ video: true });
      const screenTrack = screenStream.getVideoTracks()[0];
      if (!screenTrack) return;

      if (this.videoSender) {
        await this.videoSender.replaceTrack(screenTrack);
      } else {
        this.videoSender = this.pc.addTrack(screenTrack, screenStream);
      }

      this.isScreenSharing.set(true);
      this.activePresenterId.set(localId);

      this.speakers.update((list) => [
        {
          userId: localId,
          username: `${this.auth.username()} (Screen)`,
          stream: new MediaStream([screenTrack]),
          isLocal: true,
          videoEnabled: true,
        },
        ...list.filter((t) => !t.isLocal),
      ]);

      this.sendSignal({ type: 'screen-share-started' });

      screenTrack.onended = () => {
        this.stopScreenShare();
      };
    } catch {
      // User cancelled screen picker
    }
  }

  private async stopScreenShare(): Promise<void> {
    const localId = this.auth.userId() || 'local-me';
    this.isScreenSharing.set(false);
    if (this.activePresenterId() === localId) {
      this.activePresenterId.set(null);
    }
    this.sendSignal({ type: 'screen-share-stopped' });

    if (this.cameraOn()) {
      this.cameraOn.set(false);
      await this.toggleCamera();
    } else {
      if (this.videoSender) {
        await this.videoSender.replaceTrack(null);
      }
      this.speakers.update((list) =>
        list.map((t) => (t.isLocal ? { ...t, videoEnabled: false } : t)),
      );
      this.sendSignal({ type: 'camera-off' });
    }
  }

  muteStudent(targetUserId: string): void {
    this.sendSignal({ type: 'mute-peer', userId: targetUserId });
  }

  async toggleRecording(): Promise<void> {
    if (this.isRecording()) {
      this.mediaRecorder?.stop();
      this.isRecording.set(false);
      return;
    }

    try {
      // Prompt instructor to pick the classroom tab, window, or screen to record
      const displayStream = await navigator.mediaDevices.getDisplayMedia({
        video: true,
        audio: true,
      });

      const tracks = [...displayStream.getVideoTracks()];
      const micTracks = this.localStream?.getAudioTracks() ?? [];
      if (micTracks.length > 0) {
        tracks.push(...micTracks);
      } else {
        tracks.push(...displayStream.getAudioTracks());
      }

      const combinedStream = new MediaStream(tracks);
      this.recordedChunks = [];
      this.mediaRecorder = new MediaRecorder(combinedStream, { mimeType: 'video/webm' });

      this.mediaRecorder.ondataavailable = (e) => {
        if (e.data.size > 0) this.recordedChunks.push(e.data);
      };

      this.mediaRecorder.onstop = () => {
        displayStream.getTracks().forEach((t) => t.stop());
        const blob = new Blob(this.recordedChunks, { type: 'video/webm' });
        const dateLabel = new Date().toLocaleDateString(undefined, {
          month: 'short',
          day: 'numeric',
          year: 'numeric',
        });
        const recordingTitle = `Live Class Recording (${dateLabel})`;

        const formData = new FormData();
        formData.append('title', recordingTitle);
        formData.append('summary', `Recorded live session from ${this.sessionId}`);
        formData.append('skills', 'Live Session');
        formData.append('file', blob, `${this.sessionId}-${Date.now()}.webm`);

        this.http.post<{ mediaId: string }>('/api/v1/content/upload', formData).subscribe({
          next: (res) => {
            // If launched from a course room (/live/course-<uuid>), auto-publish as a VIDEO lesson!
            if (this.sessionId.startsWith('course-') && res.mediaId) {
              const courseId = this.sessionId.slice('course-'.length);
              this.http
                .post(`/api/v1/courses/${courseId}/lessons`, {
                  moduleTitle: 'Live Class Recordings',
                  title: recordingTitle,
                  contentType: 'VIDEO',
                  contentMarkdown: `Recorded live classroom session from **${dateLabel}**.`,
                  mediaId: res.mediaId,
                  attachments: [],
                  quizQuestions: [],
                })
                .subscribe();
            }
          },
        });
      };

      const videoTrack = displayStream.getVideoTracks()?.[0];
      if (videoTrack) {
        videoTrack.onended = () => {
          if (this.isRecording()) {
            this.mediaRecorder?.stop();
            this.isRecording.set(false);
          }
        };
      }

      this.mediaRecorder.start();
      this.isRecording.set(true);
    } catch {
      this.errorMessage.set('Screen recording cancelled or permission denied.');
    }
  }

  sendChat(): void {
    if (!this.chatDraft.trim()) return;
    this.sendSignal({ type: 'chat', text: this.chatDraft.trim() });
    this.chatDraft = '';
  }

  private sendSignal(msg: SignalMessage): void {
    if (this.ws && this.ws.readyState === WebSocket.OPEN) {
      this.ws.send(JSON.stringify(msg));
    }
  }

  private async initPeerConnection(iceServers: RTCIceServer[]): Promise<void> {
    if (this.pc) {
      this.pc.close();
    }

    this.pc = new RTCPeerConnection({ iceServers });

    this.pc.addTransceiver('video', { direction: 'recvonly' });
    this.pc.addTransceiver('audio', { direction: 'recvonly' });

    this.pc.onicecandidate = (event) => {
      if (event.candidate) {
        this.sendSignal({ type: 'candidate', candidate: event.candidate.toJSON() });
      }
    };

    this.pc.oniceconnectionstatechange = () => {
      const state = this.pc?.iceConnectionState;
      if (state === 'failed') {
        this.errorMessage.set('WebRTC media connection failed (ICE check failed).');
      } else if (state === 'connected' || state === 'completed') {
        this.errorMessage.set(null);
      }
    };

    this.pc.onnegotiationneeded = async () => {
      if (!this.pc || !this.ws || this.ws.readyState !== WebSocket.OPEN || this.makingOffer) {
        return;
      }
      try {
        this.makingOffer = true;
        const offer = await this.pc.createOffer();
        await this.pc.setLocalDescription(offer);
        this.sendSignal({ type: 'offer', sdp: offer });
      } finally {
        this.makingOffer = false;
      }
    };

    this.pc.ontrack = (event) => {
      if (event.track.kind !== 'video') {
        return;
      }

      const remoteStream = event.streams?.[0] ?? new MediaStream([event.track]);
      const speakerId = remoteStream.id.split('_')[0];
      const myId = this.auth.userId();
      if (speakerId === myId) return;

      const speakerName = this.participantsMap()[speakerId] || 'Participant';

      this.speakers.update((list) => {
        const filtered = list.filter((t) => t.userId !== speakerId);
        return [
          ...filtered,
          {
            userId: speakerId,
            username: speakerName,
            stream: remoteStream,
            isLocal: false,
            videoEnabled: true,
          },
        ];
      });

      this.sendSignal({ type: 'request-keyframe' });
    };

    const offer = await this.pc.createOffer();
    await this.pc.setLocalDescription(offer);
    this.sendSignal({ type: 'offer', sdp: offer });
  }

  private connectToRoom(): void {
    const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const wsUrl = `${proto}//${window.location.host}/ws/live?session_id=${encodeURIComponent(this.sessionId)}`;
    this.ws = new WebSocket(wsUrl);

    this.ws.onopen = () => {
      this.connected.set(true);
    };

    this.ws.onclose = () => this.connected.set(false);

    this.ws.onmessage = async (event) => {
      const msg: SignalMessage = JSON.parse(event.data);

      if (msg.type === 'ice-config') {
        await this.initPeerConnection(msg.iceServers ?? []);
      } else if (msg.type === 'offer' && msg.sdp && this.pc) {
        await this.pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
        const answer = await this.pc.createAnswer();
        await this.pc.setLocalDescription(answer);
        this.sendSignal({ type: 'answer', sdp: answer });
      } else if (msg.type === 'answer' && msg.sdp && this.pc) {
        await this.pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
      } else if (msg.type === 'candidate' && msg.candidate && this.pc) {
        await this.pc.addIceCandidate(new RTCIceCandidate(msg.candidate));
      } else if (msg.type === 'peers' && msg.participants) {
        this.participantsMap.set(msg.participants);
        this.speakers.update((list) =>
          list.map((t) => ({
            ...t,
            username: t.isLocal ? this.auth.username() : msg.participants![t.userId] || t.username,
          })),
        );
      } else if (msg.type === 'peer-left' && msg.userId) {
        this.speakers.update((list) => list.filter((t) => t.userId !== msg.userId));
        if (this.activePresenterId() === msg.userId) {
          this.activePresenterId.set(null);
        }
      } else if (msg.type === 'camera-off' && msg.userId) {
        this.speakers.update((list) =>
          list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: false } : t)),
        );
      } else if (msg.type === 'camera-on' && msg.userId) {
        this.speakers.update((list) =>
          list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: true } : t)),
        );
      } else if (msg.type === 'screen-share-started' && msg.userId) {
        this.activePresenterId.set(msg.userId);
        this.speakers.update((list) =>
          list.map((t) => (t.userId === msg.userId ? { ...t, videoEnabled: true } : t)),
        );
      } else if (msg.type === 'screen-share-stopped' && msg.userId) {
        if (this.activePresenterId() === msg.userId) {
          this.activePresenterId.set(null);
        }
      } else if (msg.type === 'force-mute') {
        this.localStream?.getAudioTracks().forEach((t) => (t.enabled = false));
        this.micOn.set(false);
        this.errorMessage.set('Your microphone was muted by the instructor.');
      } else if (msg.type === 'chat' && msg.text) {
        this.chatMessages.update((msgs) => [
          ...msgs,
          {
            userId: msg.userId || '',
            username: msg.username || 'Learner',
            text: msg.text!,
            timestamp: msg.timestamp || '',
          },
        ]);
      } else if (msg.type === 'error' && msg.text) {
        this.errorMessage.set(msg.text);
      }
    };
  }
}

