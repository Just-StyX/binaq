import { CommonModule } from '@angular/common';
import { HttpClient, HttpEventType } from '@angular/common/http';
import { Component, EventEmitter, inject, Output, signal } from '@angular/core';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';

export interface UploadResult {
  mediaId: string;
  status: string;
}

@Component({
  imports: [CommonModule, FormsModule, ReactiveFormsModule],
  selector: 'binaq-upload-modal-component',
  styleUrl: './upload-modal-component.css',
  templateUrl: './upload-modal-component.html',
})
export class UploadModalComponent {
  private readonly http = inject(HttpClient);

  @Output() close = new EventEmitter<void>();
  @Output() uploaded = new EventEmitter<UploadResult>();

  title = '';
  summary = '';
  skills = '';
  selectedFile: File | null = null;

  readonly uploading = signal(false);
  readonly progress = signal(0);
  readonly errorMessage = signal<string | null>(null);

  onFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.selectedFile = input.files && input.files.length > 0 ? input.files[0] : null;
  }

  submitUpload(): void {
    if (!this.selectedFile || !this.title.trim()) {
      return;
    }

    this.uploading.set(true);
    this.progress.set(0);
    this.errorMessage.set(null);

    const formData = new FormData();
    formData.append('title', this.title.trim());
    formData.append('summary', this.summary.trim());
    formData.append('skills', this.skills.trim());
    formData.append('file', this.selectedFile);

    this.http
      .post<UploadResult>('/api/v1/content/upload', formData, {
        reportProgress: true,
        observe: 'events',
      })
      .subscribe({
        next: (event) => {
          if (event.type === HttpEventType.UploadProgress && event.total) {
            this.progress.set(Math.round((100 * event.loaded) / event.total));
          } else if (event.type === HttpEventType.Response && event.body) {
            this.uploading.set(false);
            this.uploaded.emit(event.body);
          }
        },
        error: (err) => {
          this.uploading.set(false);
          this.errorMessage.set(
            err?.error?.message || 'Upload failed. Check file size limits and try again.',
          );
        },
      });
  }
}
