import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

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
}

@Component({
  imports: [CommonModule, FormsModule, RouterLink],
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

  enroll(course: CatalogCourseDto): void {
    this.enrollingId.set(course.id);
    this.http.post(`/api/v1/courses/${course.id}/enroll`, {}).subscribe({
      next: () => {
        this.enrollingId.set(null);
        this.router.navigate(['/courses', course.id]);
      },
      error: () => this.enrollingId.set(null),
    });
  }
}
