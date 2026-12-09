import { CommonModule } from '@angular/common';
import { RichLessonRendererComponent } from '../rich-lesson-renderer-component/rich-lesson-renderer-component';
import { HttpClient } from '@angular/common/http';
import { Component, computed, effect, ElementRef, inject, OnDestroy, OnInit, signal, ViewChild } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { BlogPostDto } from '../../binaq-utils/core/blog.models';
import { DomSanitizer, SafeHtml } from '@angular/platform-browser';
import katex from 'katex';
import Hls from 'hls.js';
import { marked } from 'marked';
import { InlineHlsPlayerComponent } from '../inline-hls-player-component/inline-hls-player-component';

@Component({
  imports: [CommonModule, RouterLink, InlineHlsPlayerComponent, RichLessonRendererComponent],
  selector: 'binaq-blog-detail-component',
  styleUrl: './blog-detail-component.css',
  templateUrl: './blog-detail-component.html',
})
export class BlogDetailComponent implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly http = inject(HttpClient);
  private readonly sanitizer = inject(DomSanitizer);

  @ViewChild('articleVideo') set videoElRef(ref: ElementRef<HTMLVideoElement> | undefined) {
    this.videoElement.set(ref?.nativeElement ?? null);
  }

  private readonly videoElement = signal<HTMLVideoElement | null>(null);
  private hlsInstance: Hls | null = null;

  readonly loading = signal(true);
  readonly post = signal<BlogPostDto | null>(null);

  readonly renderedHtml = computed<SafeHtml>(() => {
    const raw = this.post()?.contentMarkdown ?? '';
    if (!raw) return '';

    let withMath = raw.replace(/\$\$([\s\S]+?)\$\$/g, (_, expr: string) =>
      katex.renderToString(expr.trim(), { displayMode: true, throwOnError: false }),
    );

    withMath = withMath.replace(/\$([^\n$]+?)\$/g, (_, expr: string) =>
      katex.renderToString(expr.trim(), { displayMode: false, throwOnError: false }),
    );

    const html = marked.parse(withMath, { async: false }) as string;
    return this.sanitizer.bypassSecurityTrustHtml(html);
  });

  constructor() {
    effect(() => {
      const video = this.videoElement();
      const url = this.post()?.videoUrl?.trim() ?? '';
      if (!video || !url) return;

      this.destroyHls();

      if (url.endsWith('.m3u8')) {
        if (Hls.isSupported()) {
          this.hlsInstance = new Hls();
          this.hlsInstance.loadSource(url);
          this.hlsInstance.attachMedia(video);
        } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
          video.src = url;
        }
      } else {
        video.src = url;
      }
    });
  }

  ngOnInit(): void {
    this.route.paramMap.subscribe((params) => {
      const slug = params.get('slug');
      if (!slug) return;
      this.loading.set(true);
      this.http.get<BlogPostDto>(`/api/v1/public/blog/${encodeURIComponent(slug)}`).subscribe({
        next: (data) => {
          this.post.set(data);
          this.loading.set(false);
        },
        error: () => {
          this.post.set(null);
          this.loading.set(false);
        },
      });
    });
  }

  ngOnDestroy(): void {
    this.destroyHls();
  }

  private destroyHls(): void {
    if (this.hlsInstance) {
      this.hlsInstance.destroy();
      this.hlsInstance = null;
    }
  }
}
