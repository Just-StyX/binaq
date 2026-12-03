import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { FooterComponent } from '../footer-component/footer-component';

@Component({
  imports: [CommonModule, FormsModule, RouterLink, FooterComponent],
  selector: 'binaq-contact-component',
  styleUrl: './contact-component.css',
  templateUrl: './contact-component.html',
})
export class ContactComponent {
  private readonly http = inject(HttpClient);

  readonly submitting = signal(false);
  readonly submitted = signal(false);
  readonly errorMsg = signal('');

  name = '';
  email = '';
  topic = 'GENERAL';
  message = '';

  submit(): void {
    if (!this.name.trim() || !this.email.trim() || !this.message.trim()) return;
    this.submitting.set(true);
    this.errorMsg.set('');

    this.http
      .post('/api/v1/public/contact', {
        name: this.name.trim(),
        email: this.email.trim(),
        topic: this.topic,
        message: this.message.trim(),
      })
      .subscribe({
        next: () => {
          this.submitting.set(false);
          this.submitted.set(true);
        },
        error: () => {
          this.submitting.set(false);
          this.errorMsg.set('Could not send your message right now. Please try again.');
        },
      });
  }

  reset(): void {
    this.name = '';
    this.email = '';
    this.message = '';
    this.submitted.set(false);
  }
}
