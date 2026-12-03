import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, Input, OnChanges, signal, SimpleChanges } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';

export interface CourseReviewDto {
  id: string;
  courseId: string;
  userId: string;
  reviewerName: string;
  rating: number;
  comment: string;
  updatedAt: string;
}

export interface CourseReviewsSummaryDto {
  averageRating: number;
  reviewCount: number;
  reviews: CourseReviewDto[];
}

@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-course-reviews-component',
  styleUrl: './course-reviews-component.css',
  templateUrl: './course-reviews-component.html',
})
export class CourseReviewsComponent implements OnChanges {
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  @Input({ required: true }) courseId = '';

  readonly loading = signal(false);
  readonly submitting = signal(false);
  readonly summary = signal<CourseReviewsSummaryDto>({
    averageRating: 0,
    reviewCount: 0,
    reviews: [],
  });
  readonly errorMsg = signal('');
  readonly savedSuccess = signal(false);

  readonly stars = [1, 2, 3, 4, 5];
  selectedRating = 5;
  hoveredRating = 0;
  comment = '';

  ngOnChanges(changes: SimpleChanges): void {
    if (changes['courseId'] && this.courseId) {
      this.loadReviews();
    }
  }

  loadReviews(): void {
    this.loading.set(true);
    this.http
      .get<CourseReviewsSummaryDto>(`/api/v1/courses/${encodeURIComponent(this.courseId)}/reviews`)
      .subscribe({
        next: (data) => {
          this.summary.set(data);
          const myId = this.auth.userId();
          const mine = data.reviews.find((r) => r.userId === myId);
          if (mine) {
            this.selectedRating = mine.rating;
            this.comment = mine.comment;
          }
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      });
  }

  submitReview(): void {
    if (this.selectedRating < 1 || this.selectedRating > 5) return;
    this.submitting.set(true);
    this.errorMsg.set('');
    this.savedSuccess.set(false);

    this.http
      .post<CourseReviewDto>(`/api/v1/courses/${encodeURIComponent(this.courseId)}/reviews`, {
        rating: this.selectedRating,
        comment: this.comment.trim(),
      })
      .subscribe({
        next: () => {
          this.submitting.set(false);
          this.savedSuccess.set(true);
          this.loadReviews();
        },
        error: (err) => {
          this.submitting.set(false);
          this.errorMsg.set(
            err?.status === 403
              ? 'Please enroll in this course before submitting a review.'
              : 'Could not save your review right now.',
          );
        },
      });
  }
}
