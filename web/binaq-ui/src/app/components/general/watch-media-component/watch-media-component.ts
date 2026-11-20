import { Component, inject, OnInit, signal } from '@angular/core';
import { HlsPlayerComponent } from '../hls-player-component/hls-player-component';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';

interface PlaybackResponse {
  manifestUrl: string;
  title: string;
}

@Component({
  imports: [CommonModule, RouterLink, HlsPlayerComponent],
  selector: 'binaq-watch-media-component',
  styleUrl: './watch-media-component.css',
  templateUrl: './watch-media-component.html',
})
export class WatchMediaComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly http = inject(HttpClient);

  readonly playback = signal<PlaybackResponse | null>(null);

  ngOnInit(): void {
    const mediaId = this.route.snapshot.paramMap.get('mediaId')!;
    this.http.get<PlaybackResponse>(`/api/v1/media/${mediaId}/playback`).subscribe({
      next: (res) => this.playback.set(res),
    });
  }
}
