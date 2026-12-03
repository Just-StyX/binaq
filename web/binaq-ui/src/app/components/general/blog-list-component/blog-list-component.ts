import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';
import { BlogAttachmentDto, BlogPostDto } from '../../binaq-utils/core/blog.models';
import { RichLessonRendererComponent } from '../rich-lesson-renderer-component/rich-lesson-renderer-component';

@Component({
  imports: [CommonModule, FormsModule, RouterLink, RichLessonRendererComponent],
  selector: 'binaq-blog-list-component',
  styleUrl: './blog-list-component.css',
  templateUrl: './blog-list-component.html',
})
export class BlogListComponent implements OnInit {
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  readonly uploadingVideo = signal(false);
  formVideoMediaId = '';

  readonly loading = signal(true);
  readonly posts = signal<BlogPostDto[]>([]);
  readonly selectedTag = signal('');
  readonly showComposer = signal(false);
  readonly editingPostId = signal<string | null>(null);
  readonly saving = signal(false);

  readonly composerMode = signal<'split' | 'write' | 'preview'>('split');

  readonly allTags = computed(() => {
    const set = new Set<string>();
    for (const p of this.posts()) {
      for (const t of p.tags || []) set.add(t);
    }
    return Array.from(set).sort();
  });

  formTitle = '';
  formSlug = '';
  formSummary = '';
  formCoverImageUrl = '';
  formVideoUrl = '';
  formContentMarkdown = '';
  formTagsCsv = '';
  formIsPublished = true;
  formAttachments: BlogAttachmentDto[] = [];

  ngOnInit(): void {
    this.auth.loadProfile();
    this.loadPosts();
  }

  loadPosts(): void {
    this.loading.set(true);
    const endpoint = this.auth.canAuthor()
      ? '/api/v1/blog/manage'
      : `/api/v1/public/blog${this.selectedTag() ? '?tag=' + encodeURIComponent(this.selectedTag()) : ''}`;

    this.http.get<BlogPostDto[]>(endpoint).subscribe({
      next: (list) => {
        const filtered = this.selectedTag()
          ? list.filter((p) => (p.tags || []).includes(this.selectedTag()))
          : list;
        this.posts.set(filtered);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  uploadAttachment(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const fd = new FormData();
    fd.append('file', file);
    this.http.post<BlogAttachmentDto>('/api/v1/blog/media', fd).subscribe((att) => {
      this.formAttachments = [...this.formAttachments, att];
    });
  }

  removeAttachment(url: string): void {
    this.formAttachments = this.formAttachments.filter((a) => a.url !== url);
  }

  selectTag(tag: string): void {
    this.selectedTag.set(tag);
    this.loadPosts();
  }

  openNewComposer(): void {
    this.editingPostId.set(null);
    this.formTitle = '';
    this.formSlug = '';
    this.formSummary = '';
    this.formCoverImageUrl = '';
    this.formVideoUrl = '';
    this.formContentMarkdown = '';
    this.formTagsCsv = '';
    this.formIsPublished = true;
    this.formAttachments = [];
    this.showComposer.set(true);
    this.formVideoMediaId = '';
  }

  editPost(post: BlogPostDto): void {
    this.editingPostId.set(post.id);
    this.formTitle = post.title;
    this.formSlug = post.slug;
    this.formSummary = post.summary;
    this.formCoverImageUrl = post.coverImageUrl;
    this.formVideoUrl = post.videoUrl;
    this.formContentMarkdown = post.contentMarkdown;
    this.formTagsCsv = (post.tags || []).join(', ');
    this.formIsPublished = post.isPublished;
    this.formAttachments = [...(post.attachments || [])];
    this.showComposer.set(true);
    this.formVideoMediaId = post.videoMediaId || '';
  }

  uploadCover(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const fd = new FormData();
    fd.append('file', file);
    this.http.post<BlogAttachmentDto>('/api/v1/blog/media', fd).subscribe((att) => {
      this.formCoverImageUrl = att.url;
    });
  }

  uploadVideo(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.item(0);
    if (!file) return;
    this.uploadingVideo.set(true);

    const fd = new FormData();
    fd.append('title', (this.formTitle ?? '').trim() || file.name);
    fd.append('summary', (this.formSummary ?? '').trim() || 'Blog article video demonstration');
    if ((this.formTagsCsv ?? '').trim()) {
      fd.append('skills', this.formTagsCsv.trim());
    }
    fd.append('file', file);

    this.http.post<Record<string, string>>('/api/v1/content/upload', fd).subscribe({
      next: (res) => {
        const mediaId = res['mediaId'] || res['media_id'] || '';
        this.formVideoMediaId = mediaId;
        this.formVideoUrl = mediaId ? `/media/${mediaId}` : '';
        this.uploadingVideo.set(false);
      },
      error: () => this.uploadingVideo.set(false),
    });
  }

  insertInlineImage(event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const fd = new FormData();
    fd.append('file', file);
    this.http.post<BlogAttachmentDto>('/api/v1/blog/media', fd).subscribe((att) => {
      this.formContentMarkdown += `\n\n![${att.name}](${att.url})\n`;
    });
  }

  insertCrossPostLink(): void {
    const other = this.posts().find((p) => p.id !== this.editingPostId());
    const targetSlug = other ? other.slug : 'related-article-slug';
    const targetTitle = other ? other.title : 'Related Article Title';
    this.formContentMarkdown += `\n\n> **Related Reading:** [${targetTitle}](/blog/${targetSlug})\n`;
  }

  insertCodeSnippet(): void {
    this.formContentMarkdown += `\n\n\`\`\`rust\nfn main() {\n    println!("Hello from Binaq Blog!");\n}\n\`\`\`\n`;
  }

  savePost(): void {
    if (!this.formTitle.trim() || !this.formContentMarkdown.trim()) return;
    this.saving.set(true);

    const payload = {
      title: this.formTitle.trim(),
      slug: this.formSlug.trim(),
      summary: this.formSummary.trim(),
      contentMarkdown: this.formContentMarkdown,
      coverImageUrl: this.formCoverImageUrl.trim(),
      videoMediaId: (this.formVideoMediaId ?? '').trim(),
      videoUrl: this.formVideoUrl.trim(),
      attachments: this.formAttachments,
      tags: this.formTagsCsv
        .split(',')
        .map((t) => t.trim())
        .filter((t) => t.length > 0),
      isPublished: this.formIsPublished,
    };

    const req$ = this.editingPostId()
      ? this.http.put<BlogPostDto>(
          `/api/v1/blog/${encodeURIComponent(this.editingPostId()!)}`,
          payload,
        )
      : this.http.post<BlogPostDto>('/api/v1/blog', payload);

    req$.subscribe({
      next: () => {
        this.saving.set(false);
        this.showComposer.set(false);
        this.loadPosts();
      },
      error: () => this.saving.set(false),
    });
  }

  deleteCurrentPost(): void {
    if (!this.editingPostId()) return;
    this.http.delete(`/api/v1/blog/${encodeURIComponent(this.editingPostId()!)}`).subscribe(() => {
      this.showComposer.set(false);
      this.loadPosts();
    });
  }
}

