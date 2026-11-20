import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, EventEmitter, inject, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-create-course-modal-component',
  styleUrl: './create-course-modal-component.css',
  templateUrl: './create-course-modal-component.html',
})
export class CreateCourseModalComponent {
  private readonly http = inject(HttpClient);

  @Output() close = new EventEmitter<void>();
  @Output() created = new EventEmitter<void>();

  title = '';
  description = '';
  autoEnrollCreator = true;

  readonly saving = signal(false);
  readonly errorMessage = signal<string | null>(null);

  submit(): void {
    if (!this.title.trim()) return;
    this.saving.set(true);
    this.errorMessage.set(null);

    this.http
      .post('/api/v1/courses', {
        title: this.title.trim(),
        description: this.description.trim(),
        autoEnrollCreator: this.autoEnrollCreator,
      })
      .subscribe({
        next: () => {
          this.saving.set(false);
          this.created.emit();
        },
        error: (err) => {
          this.saving.set(false);
          this.errorMessage.set(err?.error?.message || 'Failed to create course.');
        },
      });
  }
}
