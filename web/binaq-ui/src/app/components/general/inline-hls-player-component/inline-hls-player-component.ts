import { HttpClient } from '@angular/common/http';
import { Component, ElementRef, EventEmitter, inject, Input, OnChanges, OnDestroy, OnInit, Output, signal, SimpleChanges, ViewChild } from '@angular/core';
import Hls from 'hls.js';

interface PlaybackUrlResponse {
  hlsManifestUrl: string;
  dashManifestUrl: string;
  expiresAtUnix: number;
  durationSeconds: number;
}

@Component({
  imports: [],
  selector: 'binaq-inline-hls-player-component',
  styleUrl: './inline-hls-player-component.css',
  templateUrl: './inline-hls-player-component.html',
})
export class InlineHlsPlayerComponent implements OnChanges, OnDestroy, OnInit {
  private readonly http = inject(HttpClient);
  @Output() watchTimeTick = new EventEmitter<number>();

  private watchInterval?: ReturnType<typeof setInterval>;
  private unrecordedSeconds = 0;

  @Input({ required: true }) mediaId = '';
  @Input() publicPlayback = false;
  @ViewChild('videoEl', { static: true }) videoRef!: ElementRef<HTMLVideoElement>;

  readonly loading = signal(false);
  readonly transcodingPending = signal(false);

  private hls?: Hls;

  ngOnInit(): void {
    const video = this.videoRef.nativeElement;
    video.addEventListener('play', () => this.startWatchTimer());
    video.addEventListener('pause', () => this.flushWatchTimer());
    video.addEventListener('ended', () => this.flushWatchTimer());
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['mediaId'] && this.mediaId) {
      this.loadStream();
    }
  }

  ngOnDestroy(): void {
    this.destroyHls();
    this.flushWatchTimer();
  }

  private startWatchTimer(): void {
    if (this.watchInterval) return;
    this.watchInterval = setInterval(() => {
      this.unrecordedSeconds += 1;
      if (this.unrecordedSeconds >= 15) {
        this.flushWatchSeconds();
      }
    }, 1000);
  }

  private flushWatchTimer(): void {
    if (this.watchInterval) {
      clearInterval(this.watchInterval);
      this.watchInterval = undefined;
    }
    this.flushWatchSeconds();
  }

  private flushWatchSeconds(): void {
    if (this.unrecordedSeconds > 0) {
      const delta = this.unrecordedSeconds;
      this.unrecordedSeconds = 0;
      this.watchTimeTick.emit(delta);
    }
  }

  loadStream(): void {
    if (!this.mediaId) return;
    this.loading.set(true);
    this.transcodingPending.set(false);
    this.destroyHls();

    const playbackEndpoint = this.publicPlayback
      ? `/api/v1/public/blog/media-playback/${encodeURIComponent(this.mediaId)}`
      : `/api/v1/media/${encodeURIComponent(this.mediaId)}/playback`;

    this.http
      .get<Record<string, any>>(playbackEndpoint)
      .subscribe({
        next: (res) => {
          this.loading.set(false);
          const streamUrl: string | undefined =
            res?.['hlsManifestUrl'] ??
            res?.['hlsUrl'] ??
            res?.['hls_manifest_url'] ??
            res?.['manifestUrl'] ??
            res?.['url'];

          if (!streamUrl) {
            this.transcodingPending.set(true);
            return;
          }

          const video = this.videoRef.nativeElement;

          if (Hls.isSupported()) {
            this.hls = new Hls();
            this.hls.loadSource(streamUrl);
            this.hls.attachMedia(video);
            this.hls.on(Hls.Events.ERROR, (_event, data) => {
              if (data.fatal) {
                this.transcodingPending.set(true);
              }
            });
          } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
            video.src = streamUrl;
          }
        },
        error: () => {
          this.loading.set(false);
          this.transcodingPending.set(true);
        },
      });
  }

  private destroyHls(): void {
    if (this.hls) {
      this.hls.destroy();
      this.hls = undefined;
    }
  }
}
