import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, OnInit, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

export interface CoursePerformanceItemDto {
  courseId: string;
  courseTitle: string;
  status: string;
  completionPct: number;
  completedLessons: number;
  totalLessons: number;
  averageQuizScore: number | null;
  watchTimeSeconds: number;
  enrolledAt: string;
  completedAt: string;
}

export interface LearnerPerformanceDto {
  totalEnrolledCourses: number;
  completedCourses: number;
  overallCompletionPct: number;
  overallQuizAverage: number | null;
  totalWatchTimeSeconds: number;
  totalQuizzesTaken: number;
  courses: CoursePerformanceItemDto[];
}

@Component({
  imports: [CommonModule, RouterLink],
  selector: 'binaq-student-performance-component',
  styleUrl: './student-performance-component.css',
  templateUrl: './student-performance-component.html',
})
export class StudentPerformanceComponent implements OnInit {
  private readonly http = inject(HttpClient);

  readonly loading = signal(true);
  readonly stats = signal<LearnerPerformanceDto | null>(null);

  ngOnInit(): void {
    this.http.get<LearnerPerformanceDto>('/api/v1/courses/me/performance').subscribe({
      next: (data) => {
        this.stats.set(data);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  formatWatchTime(seconds: number): string {
    if (!seconds || seconds <= 0) return '0m';
    const hrs = Math.floor(seconds / 3600);
    const mins = Math.floor((seconds % 3600) / 60);
    if (hrs > 0) return `${hrs}h ${mins}m`;
    return mins > 0 ? `${mins}m` : `${seconds}s`;
  }

  downloadCertificate(course: CoursePerformanceItemDto): void {
    this.http
      .get(`/api/v1/courses/${encodeURIComponent(course.courseId)}/certificate`, {
        responseType: 'blob',
      })
      .subscribe((blob) => {
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        const safe = course.courseTitle.replace(/[^a-z0-9]+/gi, '_');
        a.href = url;
        a.download = `Binaq_Certificate_${safe}.pdf`;
        a.click();
        URL.revokeObjectURL(url);
      });
  }
}
