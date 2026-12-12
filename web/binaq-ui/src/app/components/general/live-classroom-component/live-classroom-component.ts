import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, ElementRef, HostListener, OnDestroy, OnInit, ViewChild, computed, inject, input, signal } from '@angular/core';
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
    | 'request-keyframe'
    | 'wb-stroke'
    | 'wb-clear'
    | 'wb-sync'
    | 'wb-toggle'
    | 'wb-undo'
    | 'wb-redo';
  stroke?: WhiteboardStroke;
  strokes?: WhiteboardStroke[];
  strokeId?: string;
  active?: boolean;
  userId?: string;
  username?: string;
  text?: string;
  timestamp?: string;
  participants?: Record<string, string>;
  iceServers?: RTCIceServer[];
  sdp?: RTCSessionDescriptionInit;
  candidate?: RTCIceCandidateInit;
}

export interface WhiteboardPoint {
  x: number; // Normalized 0..1
  y: number; // Normalized 0..1
  p?: number; // Apple Pencil pressure 0..1
}

export interface WhiteboardStroke {
  id: string;
  tool: 'pen' | 'highlighter' | 'eraser';
  color: string;
  width: number;
  points: WhiteboardPoint[];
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

  private redoStack: WhiteboardStroke[] = [];
  private tempBarrelEraser = false;

  readonly canUndo = signal(false);
  readonly canRedo = signal(false);

  @HostListener('window:keydown', ['$event'])
  onWindowKeyDown(event: KeyboardEvent): void {
    if (!this.whiteboardOpen()) return;
    const tag = (event.target as HTMLElement)?.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA') return;

    if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'z') {
      event.preventDefault();
      if (event.shiftKey) {
        this.redoWhiteboard();
      } else {
        this.undoWhiteboard();
      }
    } else if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'y') {
      event.preventDefault();
      this.redoWhiteboard();
    }
  }

  private syncUndoRedoSignals(): void {
    const myPrefix = `${this.auth.userId() || 'local'}:`;
    this.canUndo.set(this.allStrokes.some((s) => s.id.startsWith(myPrefix)));
    this.canRedo.set(this.redoStack.length > 0);
  }

  undoWhiteboard(): void {
    const myPrefix = `${this.auth.userId() || 'local'}:`;
    for (let i = this.allStrokes.length - 1; i >= 0; i--) {
      if (this.allStrokes[i].id.startsWith(myPrefix)) {
        const [removed] = this.allStrokes.splice(i, 1);
        this.redoStack.push(removed);
        this.syncUndoRedoSignals();
        this.resizeAndRedrawWhiteboard();
        this.sendSignal({ type: 'wb-undo', strokeId: removed.id });
        return;
      }
    }
  }

  redoWhiteboard(): void {
    const restored = this.redoStack.pop();
    if (!restored) return;
    this.allStrokes.push(restored);
    this.syncUndoRedoSignals();
    this.resizeAndRedrawWhiteboard();
    this.sendSignal({ type: 'wb-redo', stroke: restored });
  }

  @ViewChild('wbCanvas') set wbCanvasRef(ref: ElementRef<HTMLCanvasElement> | undefined) {
    this.wbCanvasEl = ref?.nativeElement;
    if (this.wbCanvasEl) {
      setTimeout(() => this.resizeAndRedrawWhiteboard(), 0);
    }
  }

  private wbCanvasEl?: HTMLCanvasElement;
  private isDrawing = false;
  private currentStroke: WhiteboardStroke | null = null;
  private allStrokes: WhiteboardStroke[] = [];

  readonly whiteboardOpen = signal(false);
  readonly wbTool = signal<'pen' | 'highlighter' | 'eraser'>('pen');
  readonly wbColor = signal('#0f172a');
  readonly wbWidth = signal(3);
  readonly wbGrid = signal<'blank' | 'grid' | 'lined'>('grid');
  readonly wbPalette = ['#0f172a', '#4f46e5', '#059669', '#dc2626', '#d97706', '#0284c7'];

  toggleWhiteboard(): void {
    const next = !this.whiteboardOpen();
    this.whiteboardOpen.set(next);
    if (this.auth.canAuthor()) {
      this.sendSignal({ type: 'wb-toggle', active: next });
    }
    if (next) {
      setTimeout(() => this.resizeAndRedrawWhiteboard(), 0);
    }
  }

  setWbGrid(mode: 'blank' | 'grid' | 'lined'): void {
    this.wbGrid.set(mode);
    this.resizeAndRedrawWhiteboard();
  }

  clearWhiteboard(): void {
    this.allStrokes = [];
    this.redoStack = [];
    this.syncUndoRedoSignals();
    this.resizeAndRedrawWhiteboard();
    if (this.auth.canAuthor()) {
      this.sendSignal({ type: 'wb-clear' });
    }
  }

  exportWhiteboardPng(): void {
    if (!this.wbCanvasEl) return;
    const link = document.createElement('a');
    link.download = `binaq-whiteboard-${this.sessionId}.png`;
    link.href = this.wbCanvasEl.toDataURL('image/png');
    link.click();
  }

  onWbPointerMove(event: PointerEvent): void {
    if (!this.isDrawing || !this.currentStroke || !this.wbCanvasEl) return;
    event.preventDefault();

    const events = event.getCoalescedEvents ? event.getCoalescedEvents() : [event];
    for (const ev of events) {
      const prev = this.currentStroke.points[this.currentStroke.points.length - 1];
      const next = this.getNormalizedPoint(ev);
      this.currentStroke.points.push(next);
      this.drawStrokeSegment(this.currentStroke, prev, next);
    }
  }

  onWbPointerDown(event: PointerEvent): void {
    if (!this.wbCanvasEl) return;
    if (event.pointerType === 'touch' && this.isDrawing) return;

    event.preventDefault();
    this.wbCanvasEl.setPointerCapture(event.pointerId);
    this.isDrawing = true;

    // Detect hardware stylus eraser:
    // - Wacom / XP-Pen / Huion flipped pen eraser or barrel eraser button (button === 5 or buttons & 32)
    // - Secondary barrel button right-click (button === 2 or buttons === 2)
    const isHardwareEraser =
      event.button === 5 || (event.buttons & 32) !== 0 || event.button === 2 || event.buttons === 2;

    this.tempBarrelEraser = isHardwareEraser && this.wbTool() !== 'eraser';
    const activeTool = isHardwareEraser ? 'eraser' : this.wbTool();

    const myId = this.auth.userId() || 'local';
    const pt = this.getNormalizedPoint(event);
    this.currentStroke = {
      id: `${myId}:${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
      tool: activeTool,
      color: this.wbColor(),
      width: this.wbWidth(),
      points: [pt],
    };
    this.drawStrokeSegment(this.currentStroke, pt, pt);
  }

  onWbPointerUp(event: PointerEvent): void {
    if (!this.isDrawing || !this.currentStroke) return;
    if (this.wbCanvasEl?.hasPointerCapture(event.pointerId)) {
      this.wbCanvasEl.releasePointerCapture(event.pointerId);
    }
    this.isDrawing = false;
    this.tempBarrelEraser = false;
    this.allStrokes.push(this.currentStroke);
    this.redoStack = [];
    this.syncUndoRedoSignals();
    this.sendSignal({ type: 'wb-stroke', stroke: this.currentStroke });
    this.currentStroke = null;
  }

  private getNormalizedPoint(event: PointerEvent): WhiteboardPoint {
    const rect = this.wbCanvasEl!.getBoundingClientRect();
    return {
      x: Math.max(0, Math.min(1, (event.clientX - rect.left) / rect.width)),
      y: Math.max(0, Math.min(1, (event.clientY - rect.top) / rect.height)),
      p: event.pressure && event.pressure > 0 ? event.pressure : 0.5,
    };
  }

  private resizeAndRedrawWhiteboard(): void {
    const canvas = this.wbCanvasEl;
    if (!canvas) return;
    const rect = canvas.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    if (rect.width > 0 && rect.height > 0) {
      canvas.width = Math.round(rect.width * dpr);
      canvas.height = Math.round(rect.height * dpr);
    }
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, canvas.width, canvas.height);

    // Optional math grid or lined paper background
    const grid = this.wbGrid();
    if (grid !== 'blank') {
      ctx.strokeStyle = '#e2e8f0';
      ctx.lineWidth = 1 * dpr;
      const step = 32 * dpr;
      for (let y = step; y < canvas.height; y += step) {
        ctx.beginPath();
        ctx.moveTo(0, y);
        ctx.lineTo(canvas.width, y);
        ctx.stroke();
      }
      if (grid === 'grid') {
        for (let x = step; x < canvas.width; x += step) {
          ctx.beginPath();
          ctx.moveTo(x, 0);
          ctx.lineTo(x, canvas.height);
          ctx.stroke();
        }
      }
    }

    for (const stroke of this.allStrokes) {
      for (let i = 1; i < stroke.points.length; i++) {
        this.drawStrokeSegment(stroke, stroke.points[i - 1], stroke.points[i]);
      }
      if (stroke.points.length === 1) {
        this.drawStrokeSegment(stroke, stroke.points[0], stroke.points[0]);
      }
    }
  }

  private drawStrokeSegment(
    stroke: WhiteboardStroke,
    from: WhiteboardPoint,
    to: WhiteboardPoint,
  ): void {
    const canvas = this.wbCanvasEl;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const pressureScale = stroke.tool === 'pen' ? 0.65 + (to.p ?? 0.5) * 0.85 : 1;

    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';

    if (stroke.tool === 'eraser') {
      ctx.strokeStyle = '#ffffff';
      ctx.lineWidth = stroke.width * 5 * dpr;
      ctx.globalAlpha = 1;
    } else if (stroke.tool === 'highlighter') {
      ctx.strokeStyle = stroke.color;
      ctx.lineWidth = stroke.width * 4 * dpr;
      ctx.globalAlpha = 0.28;
    } else {
      ctx.strokeStyle = stroke.color;
      ctx.lineWidth = stroke.width * pressureScale * dpr;
      ctx.globalAlpha = 1;
    }

    ctx.beginPath();
    ctx.moveTo(from.x * canvas.width, from.y * canvas.height);
    ctx.lineTo(to.x * canvas.width, to.y * canvas.height);
    ctx.stroke();
    ctx.restore();
  }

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
      } else if (msg.type === 'wb-stroke' && msg.stroke) {
        this.allStrokes.push(msg.stroke);
        if (!this.whiteboardOpen()) {
          this.whiteboardOpen.set(true);
          setTimeout(() => this.resizeAndRedrawWhiteboard(), 0);
        } else {
          for (let i = 1; i < msg.stroke.points.length; i++) {
            this.drawStrokeSegment(msg.stroke, msg.stroke.points[i - 1], msg.stroke.points[i]);
          }
        }
      } else if (msg.type === 'wb-sync' && msg.strokes) {
        this.allStrokes = msg.strokes;
        this.whiteboardOpen.set(true);
        setTimeout(() => this.resizeAndRedrawWhiteboard(), 0);
      } else if (msg.type === 'wb-toggle') {
        this.whiteboardOpen.set(Boolean(msg.active));
        if (msg.active) {
          setTimeout(() => this.resizeAndRedrawWhiteboard(), 0);
        }
      } else if (msg.type === 'wb-clear') {
        this.allStrokes = [];
        this.redoStack = [];
        this.syncUndoRedoSignals();
        this.resizeAndRedrawWhiteboard();
      } else if (msg.type === 'wb-undo' && msg.strokeId) {
        this.allStrokes = this.allStrokes.filter((s) => s.id !== msg.strokeId);
        this.resizeAndRedrawWhiteboard();
      } else if (msg.type === 'wb-redo' && msg.stroke) {
        this.allStrokes.push(msg.stroke);
        this.resizeAndRedrawWhiteboard();
      }
    };
  }
}

