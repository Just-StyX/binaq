import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { AttachmentDto, RichLessonRendererComponent } from '../rich-lesson-renderer-component/rich-lesson-renderer-component';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { QuizBuilderComponent } from '../quiz-builder-component/quiz-builder-component';
import { QuizQuestionDto } from '../../binaq-utils/core/quiz.model';
import { QuizPlayerComponent } from '../quiz-player-component/quiz-player-component';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';
import { InlineHlsPlayerComponent } from '../inline-hls-player-component/inline-hls-player-component';
import { CourseGradeBookModalComponent } from '../course-grade-book-modal-component/course-grade-book-modal-component';
import { LessonDiscussionComponent } from '../lesson-discussion-component/lesson-discussion-component';
import { ScheduleReminderModalComponent } from '../schedule-reminder-modal-component/schedule-reminder-modal-component';
import { OfficeHoursModalComponent } from '../office-hours-modal-component/office-hours-modal-component';
import { CourseReviewsComponent } from '../course-reviews-component/course-reviews-component';
import { PaymentCheckoutModalComponent } from '../payment-checkout-modal-component/payment-checkout-modal-component';

export interface LessonDto {
  id: string;
  title: string;
  contentType: string;
  mediaId: string;
  orderIndex: number;
  isCompleted: boolean;
  contentMarkdown: string;
  attachments: AttachmentDto[];
  quizQuestions: QuizQuestionDto[];
  quizScore: number | null;
}

export interface ModuleDto {
  id: string;
  title: string;
  orderIndex: number;
  lessons: LessonDto[];
}

export interface CourseDetailDto {
  id: string;
  title: string;
  description: string;
  instructorId: string;
  modules: ModuleDto[];
  billingType: 'FREE' | 'ONE_TIME' | 'SUBSCRIPTION' | string;
  billingInterval: string;
  priceCents: number;
  currency: string;
  hasActiveAccess: boolean;
  accessExpiresAt: string;
}

@Component({
  imports: [
    CommonModule,
    FormsModule,
    RouterLink,
    RichLessonRendererComponent,
    QuizBuilderComponent,
    QuizPlayerComponent,
    InlineHlsPlayerComponent,
    CourseGradeBookModalComponent,
    LessonDiscussionComponent,
    ScheduleReminderModalComponent,
    OfficeHoursModalComponent,
    CourseReviewsComponent,
    PaymentCheckoutModalComponent,
  ],
  selector: 'binaq-course-detail-component',
  styleUrl: './course-detail-component.css',
  templateUrl: './course-detail-component.html',
})
export class CourseDetailComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);
  readonly showGradebook = signal(false);

  readonly course = signal<CourseDetailDto | null>(null);
  readonly activeLesson = signal<LessonDto | null>(null);
  readonly showAddLesson = signal(false);
  readonly showEditCourse = signal(false);
  readonly saving = signal(false);
  readonly updatingProgress = signal(false);

  readonly showCourseCheckout = signal(false);
  editCourseBillingType: 'FREE' | 'ONE_TIME' | 'SUBSCRIPTION' = 'FREE';
  editCourseBillingInterval: 'MONTHLY' | 'QUARTERLY' | 'SEMI_ANNUAL' | 'YEARLY' = 'MONTHLY';
  editCoursePriceDollars = 0;

  showScheduleModal = signal(false);
  showOfficeHours = signal(false);

  // Edit Course Modal Fields
  editCourseTitle = '';
  editCourseDescription = '';

  // Add Lesson & Quiz Modal Fields
  moduleTitle = 'Module 1: Foundations';
  lessonTitle = '';
  contentMarkdown = '';
  quizQuestions: QuizQuestionDto[] = [];
  readonly uploadedMediaId = signal('');
  readonly uploadedAttachments = signal<AttachmentDto[]>([]);
  readonly editingLessonId = signal<string | null>(null);

  readonly completionPct = computed(() => {
    const c = this.course();
    if (!c || !c.modules?.length) return 0;

    const allLessons = c.modules.flatMap((m) => m.lessons || []);
    if (allLessons.length === 0) return 0;

    const completedCount = allLessons.filter((l) => l.isCompleted).length;
    return Math.round((completedCount / allLessons.length) * 100);
  });

  courseId = '';
  readonly downloadingCert = signal(false);

  ngOnInit(): void {
    this.courseId = this.route.snapshot.paramMap.get('courseId') ?? '';
    this.loadCourse();
  }

  downloadCertificate(): void {
    if (!this.courseId) return;
    this.downloadingCert.set(true);

    this.http
      .get(`/api/v1/courses/${encodeURIComponent(this.courseId)}/certificate`, {
        responseType: 'blob',
      })
      .subscribe({
        next: (blob) => {
          this.downloadingCert.set(false);
          const url = URL.createObjectURL(blob);
          const a = document.createElement('a');
          const safeTitle = (this.course()?.title || 'Course').replace(/[^a-z0-9]+/gi, '_');
          a.href = url;
          a.download = `Binaq_Certificate_${safeTitle}.pdf`;
          a.click();
          URL.revokeObjectURL(url);
        },
        error: () => this.downloadingCert.set(false),
      });
  }

  openCourseLiveRoom(): void {
    if (!this.courseId) return;
    this.router.navigate(['/live', `course-${this.courseId}`]);
  }

  recordWatchTime(lesson: LessonDto, deltaSeconds: number): void {
    this.http
      .post(`/api/v1/courses/${this.courseId}/lessons/${lesson.id}/progress`, {
        completed: lesson.isCompleted,
        quizScore: lesson.quizScore,
        watchTimeSeconds: deltaSeconds,
      })
      .subscribe();
  }

  openCreateLessonModal(): void {
    this.editingLessonId.set(null);
    this.moduleTitle = 'Module 1: Foundations';
    this.lessonTitle = '';
    this.contentMarkdown = '';
    this.quizQuestions = [];
    this.uploadedMediaId.set('');
    this.uploadedAttachments.set([]);
    this.showAddLesson.set(true);
  }

  startNewLiveClass(): void {
    const courseTitle = this.course()?.title || 'course';
    const slug = courseTitle
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, '-')
      .replace(/(^-|-$)/g, '')
      .slice(0, 20);
    const randomCode = Math.random().toString(36).substring(2, 8);
    const sessionId = `${slug || 'class'}-${randomCode}`;
    this.router.navigate(['/live', sessionId]);
  }

  openEditLessonModal(lesson: LessonDto): void {
    this.editingLessonId.set(lesson.id);
    this.lessonTitle = lesson.title;
    this.contentMarkdown = lesson.contentMarkdown;
    this.uploadedMediaId.set(lesson.mediaId || '');
    this.uploadedAttachments.set([...(lesson.attachments || [])]);
    // Deep clone quiz questions so edits don't mutate active view until saved
    this.quizQuestions = JSON.parse(JSON.stringify(lesson.quizQuestions || []));
    this.showAddLesson.set(true);
  }

  removeUploadedAttachment(url: string): void {
    this.uploadedAttachments.update((list) => list.filter((a) => a.url !== url));
  }

  saveLesson(): void {
    if (!this.lessonTitle.trim()) return;
    this.saving.set(true);

    const contentType =
      this.quizQuestions.length > 0 ? 'QUIZ' : this.uploadedMediaId() ? 'VIDEO' : 'ARTICLE';

    const editId = this.editingLessonId();
    const request$ = editId
      ? this.http.put(`/api/v1/courses/${this.courseId}/lessons/${editId}`, {
          title: this.lessonTitle,
          contentType,
          contentMarkdown: this.contentMarkdown,
          mediaId: this.uploadedMediaId(),
          attachments: this.uploadedAttachments(),
          quizQuestions: this.quizQuestions,
        })
      : this.http.post(`/api/v1/courses/${this.courseId}/lessons`, {
          moduleTitle: this.moduleTitle,
          title: this.lessonTitle,
          contentType,
          contentMarkdown: this.contentMarkdown,
          mediaId: this.uploadedMediaId(),
          attachments: this.uploadedAttachments(),
          quizQuestions: this.quizQuestions,
        });

    request$.subscribe({
      next: () => {
        this.saving.set(false);
        this.showAddLesson.set(false);
        this.editingLessonId.set(null);
        this.lessonTitle = '';
        this.contentMarkdown = '';
        this.quizQuestions = [];
        this.uploadedMediaId.set('');
        this.uploadedAttachments.set([]);
        this.loadCourse();
      },
      error: () => this.saving.set(false),
    });
  }

  loadCourse(): void {
    if (!this.courseId) {
      return;
    }
    this.http.get<CourseDetailDto>(`/api/v1/courses/${this.courseId}`).subscribe({
      next: (data) => {
        this.course.set(data);
        const currentId = this.activeLesson()?.id;
        if (currentId) {
          const refreshed = data.modules.flatMap((m) => m.lessons).find((l) => l.id === currentId);
          this.activeLesson.set(refreshed ?? null);
        } else if (data.modules.length > 0 && data.modules[0].lessons.length > 0) {
          this.activeLesson.set(data.modules[0].lessons[0]);
        }
      },
    });
  }

  // --- Course Edit & Delete ---

  openEditCourseModal(): void {
    const c = this.course();
    if (!c) return;
    this.editCourseTitle = c.title;
    this.editCourseDescription = c.description;
    this.editCourseBillingType = (c.billingType as 'FREE' | 'ONE_TIME' | 'SUBSCRIPTION') || 'FREE';
    this.editCourseBillingInterval =
      (c.billingInterval as 'MONTHLY' | 'QUARTERLY' | 'SEMI_ANNUAL' | 'YEARLY') || 'MONTHLY';
    this.editCoursePriceDollars = (c.priceCents || 0) / 100;
    this.showEditCourse.set(true);
  }

  saveCourseEdit(): void {
    if (!this.editCourseTitle.trim()) return;
    const priceCents =
      this.editCourseBillingType === 'FREE'
        ? 0
        : Math.max(0, Math.round((Number(this.editCoursePriceDollars) || 0) * 100));

    this.http
      .put(`/api/v1/courses/${this.courseId}`, {
        title: this.editCourseTitle.trim(),
        description: this.editCourseDescription.trim(),
        billingType: priceCents === 0 ? 'FREE' : this.editCourseBillingType,
        billingInterval:
          this.editCourseBillingType === 'SUBSCRIPTION' ? this.editCourseBillingInterval : '',
        priceCents,
        currency: this.course()?.currency || 'USD',
      })
      .subscribe({
        next: () => {
          this.showEditCourse.set(false);
          this.loadCourse();
        },
      });
  }

  deleteCourse(): void {
    if (!confirm('Delete this course and all of its modules and lessons?')) return;
    this.http.delete(`/api/v1/courses/${this.courseId}`).subscribe({
      next: () => this.router.navigate(['/courses']),
    });
  }

  // --- Module Rename & Delete ---

  renameModule(mod: ModuleDto): void {
    const nextTitle = prompt('Rename module:', mod.title);
    if (!nextTitle || !nextTitle.trim() || nextTitle.trim() === mod.title) return;

    this.http
      .put(`/api/v1/courses/${this.courseId}/modules/${mod.id}`, {
        title: nextTitle.trim(),
      })
      .subscribe({
        next: () => this.loadCourse(),
      });
  }

  deleteModule(moduleId: string): void {
    if (!confirm('Delete this module and all lessons inside it?')) return;
    this.http.delete(`/api/v1/courses/${this.courseId}/modules/${moduleId}`).subscribe({
      next: () => this.loadCourse(),
    });
  }

  // --- Lesson Creation, Deletion & Quiz Progress ---

  deleteLesson(lessonId: string): void {
    if (!confirm('Delete this lesson?')) return;
    this.http.delete(`/api/v1/courses/${this.courseId}/lessons/${lessonId}`).subscribe({
      next: () => {
        if (this.activeLesson()?.id === lessonId) {
          this.activeLesson.set(null);
        }
        this.loadCourse();
      },
    });
  }

  onVideoSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;

    const formData = new FormData();
    formData.append('title', this.lessonTitle || file.name);
    formData.append('summary', 'Course lesson video');
    formData.append('skills', '');
    formData.append('file', file);

    this.http.post<{ mediaId: string }>('/api/v1/content/upload', formData).subscribe({
      next: (res) => this.uploadedMediaId.set(res.mediaId),
    });
  }

  onAttachmentsSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    if (!input.files) return;

    Array.from(input.files).forEach((file) => {
      const formData = new FormData();
      formData.append('file', file);

      this.http.post<AttachmentDto>('/api/v1/courses/attachments', formData).subscribe({
        next: (att) => this.uploadedAttachments.update((list) => [...list, att]),
      });
    });
  }

  toggleLessonComplete(lesson: LessonDto): void {
    const nextCompleted = !lesson.isCompleted;
    this.updatingProgress.set(true);

    this.http
      .post<{ success: boolean; updatedCoursePercentage: number }>(
        `/api/v1/courses/${this.courseId}/lessons/${lesson.id}/progress`,
        { completed: nextCompleted, quizScore: lesson.quizScore },
      )
      .subscribe({
        next: () => {
          this.updatingProgress.set(false);
          this.loadCourse();
        },
        error: () => this.updatingProgress.set(false),
      });
  }

  onQuizSubmitted(lesson: LessonDto, scorePct: number): void {
    this.http
      .post<{ success: boolean; updatedCoursePercentage: number }>(
        `/api/v1/courses/${this.courseId}/lessons/${lesson.id}/progress`,
        { completed: true, quizScore: scorePct },
      )
      .subscribe({
        next: () => this.loadCourse(),
      });
  }
}
