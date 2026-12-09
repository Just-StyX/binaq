import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, computed, EventEmitter, inject, Input, OnInit, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

export interface CourseGradebookDto {
  courseId: string;
  courseTitle: string;
  totalEnrolled: number;
  averageCompletionPct: number;
  averageQuizScore: number | null;
  students: StudentGradebookRowDto[];
}

export interface QuizAttemptSummary {
  id: string;
  scorePct: number;
  status: string;
  instructorFeedback: string;
  submittedAt: string;
}

export interface LessonGradeDto {
  lessonId: string;
  lessonTitle: string;
  contentType: string;
  isCompleted: boolean;
  quizScore: number | null;
  watchTimeSeconds: number;
  attempts: QuizAttemptSummary[];
}

export interface StudentGradebookRowDto {
  userId: string;
  studentName: string;
  studentEmail: string;
  status: string;
  completionPct: number;
  completedLessons: number;
  totalLessons: number;
  averageQuizScore: number | null;
  totalQuizAttempts: number;
  totalWatchTimeSeconds: number;
  enrolledAt: string;
  completedAt: string;
  lessonGrades: LessonGradeDto[];
}


@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-course-grade-book-modal-component',
  styleUrl: './course-grade-book-modal-component.css',
  templateUrl: './course-grade-book-modal-component.html',
})
export class CourseGradeBookModalComponent implements OnInit {
  private readonly http = inject(HttpClient);

  @Input({ required: true }) courseId = '';
  @Output() close = new EventEmitter<void>();

  readonly loading = signal(true);
  readonly gradebook = signal<CourseGradebookDto | null>(null);
  readonly expandedUserId = signal<string | null>(null);
  searchQuery = '';

  readonly filteredStudents = computed(() => {
    const gb = this.gradebook();
    if (!gb) return [];
    const q = this.searchQuery.trim().toLowerCase();
    if (!q) return gb.students;
    return gb.students.filter(
      (s) =>
        (s.studentName || '').toLowerCase().includes(q) ||
        (s.studentEmail || '').toLowerCase().includes(q) ||
        s.userId.toLowerCase().includes(q) ||
        s.status.toLowerCase().includes(q),
    );
  });

  ngOnInit(): void {
    this.http
      .get<CourseGradebookDto>(`/api/v1/courses/${encodeURIComponent(this.courseId)}/gradebook`)
      .subscribe({
        next: (data) => {
          this.gradebook.set(data);
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      });
  }

  toggleExpanded(userId: string): void {
    this.expandedUserId.update((curr) => (curr === userId ? null : userId));
  }

  formatDuration(totalSeconds: number): string {
    if (!totalSeconds || totalSeconds <= 0) return '0m 0s';
    const mins = Math.floor(totalSeconds / 60);
    const secs = totalSeconds % 60;
    return `${mins}m ${secs}s`;
  }

  exportCsv(): void {
    const gb = this.gradebook();
    if (!gb) return;

    const header = [
      'Student Name',
      'Email',
      'User ID',
      'Status',
      'Completion %',
      'Completed Lessons',
      'Total Lessons',
      'Quiz Attempts',
      'Average Quiz Score %',
      'Watch Time (Seconds)',
      'Enrolled At',
    ];
    const rows = gb.students.map((s) => [
      `"${(s.studentName || 'Learner').replace(/"/g, '""')}"`,
      `"${(s.studentEmail || '').replace(/"/g, '""')}"`,
      s.userId,
      s.status,
      s.completionPct.toFixed(1),
      s.completedLessons,
      s.totalLessons,
      s.totalQuizAttempts ?? 0,
      s.averageQuizScore !== null ? s.averageQuizScore.toFixed(1) : '',
      s.totalWatchTimeSeconds,
      s.enrolledAt,
    ]);

    const csv = [header, ...rows].map((r) => r.join(',')).join('\n');
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${gb.courseTitle.replace(/[^a-z0-9]+/gi, '_').toLowerCase()}_gradebook.csv`;
    a.click();
    URL.revokeObjectURL(url);
  }
}
