import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { PaymentCheckoutModalComponent } from '../payment-checkout-modal-component/payment-checkout-modal-component';

export interface CatalogCourseDto {
  id: string;
  title: string;
  description: string;
  instructorId: string;
  moduleCount: number;
  lessonCount: number;
  isEnrolled: boolean;
  completionPercentage: number;
  averageRating: number;
  reviewCount: number;
  billingType: 'FREE' | 'ONE_TIME' | 'SUBSCRIPTION' | string;
  billingInterval: string;
  priceCents: number;
  currency: string;
  accessExpiresAt: string;
}

@Component({
  imports: [CommonModule, FormsModule, RouterLink, PaymentCheckoutModalComponent],
  selector: 'binaq-course-catalog-component',
  styleUrl: './course-catalog-component.css',
  templateUrl: './course-catalog-component.html',
})
export class CourseCatalogComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);

  readonly courses = signal<CatalogCourseDto[]>([]);
  readonly loading = signal(true);
  readonly enrollingId = signal<string | null>(null);
  readonly checkoutCourse = signal<CatalogCourseDto | null>(null);
  searchQuery = '';

  readonly filteredCourses = computed(() => {
    const q = this.searchQuery.trim().toLowerCase();
    if (!q) return this.courses();
    return this.courses().filter(
      (c) =>
        c.title.toLowerCase().includes(q) ||
        (c.description && c.description.toLowerCase().includes(q)),
    );
  });

  ngOnInit(): void {
    this.http.get<CatalogCourseDto[]>('/api/v1/courses').subscribe({
      next: (data) => {
        this.courses.set(data);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  formatInterval(interval: string): string {
    switch (interval) {
      case 'MONTHLY':
        return 'mo';
      case 'QUARTERLY':
        return 'qtr';
      case 'SEMI_ANNUAL':
        return '6 mos';
      case 'YEARLY':
        return 'yr';
      default:
        return interval.toLowerCase();
    }
  }

  enroll(course: CatalogCourseDto): void {
    if (course.priceCents > 0 && course.billingType !== 'FREE') {
      this.checkoutCourse.set(course);
      return;
    }

    this.enrollingId.set(course.id);
    this.http.post(`/api/v1/courses/${course.id}/enroll`, {}).subscribe({
      next: () => {
        this.enrollingId.set(null);
        this.router.navigate(['/courses', course.id]);
      },
      error: () => this.enrollingId.set(null),
    });
  }

  onCheckoutCompleted(course: CatalogCourseDto): void {
    this.checkoutCourse.set(null);
    this.router.navigate(['/courses', course.id]);
  }
}
