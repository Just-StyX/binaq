import { CommonModule } from '@angular/common';
import { Component, ElementRef, input, OnChanges, OnDestroy, ViewChild } from '@angular/core';
import Hls from 'hls.js';


@Component({
  imports: [CommonModule],
  selector: 'binaq-hls-player-component',
  styleUrl: './hls-player-component.css',
  templateUrl: './hls-player-component.html',
})
export class HlsPlayerComponent implements OnChanges, OnDestroy {
  // @Input({ required: true }) manifestUrl!: string;
  manifestUrl = input.required<string>();
  @ViewChild('videoEl', { static: true }) videoRef!: ElementRef<HTMLVideoElement>;

  private hls?: Hls;

  ngOnChanges(): void {
    const video = this.videoRef.nativeElement;
    if (this.hls) {
      this.hls.destroy();
    }

    if (Hls.isSupported()) {
      this.hls = new Hls({
        xhrSetup: (xhr) => {
          xhr.withCredentials = true;
        },
      });
      this.hls.loadSource(this.manifestUrl());
      this.hls.attachMedia(video);
    } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
      video.src = this.manifestUrl();
    }
  }

  ngOnDestroy(): void {
    this.hls?.destroy();
  }
}
