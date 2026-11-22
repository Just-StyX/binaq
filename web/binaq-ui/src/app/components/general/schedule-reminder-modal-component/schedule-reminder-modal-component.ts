import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, EventEmitter, inject, Input, OnInit, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';

interface ScheduledTaskDto {
  id: string;
  courseId: string;
  taskType: string;
  title: string;
  message: string;
  actionUrl: string;
  runAt: string;
  recurrenceIntervalSeconds: number;
  status: string;
}

interface CourseGradebookSummary {
  students: { userId: string }[];
}

@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-schedule-reminder-modal-component',
  styleUrl: './schedule-reminder-modal-component.css',
  templateUrl: './schedule-reminder-modal-component.html',
})
export class ScheduleReminderModalComponent implements OnInit {
  private readonly http = inject(HttpClient);

  @Input({ required: true }) courseId = '';
  @Output() close = new EventEmitter<void>();

  readonly submitting = signal(false);
  readonly tasks = signal<ScheduledTaskDto[]>([]);
  readonly enrolledStudentIds = signal<string[]>([]);

  taskType = 'LIVE_CLASS_REMINDER';
  runAtLocal = '';
  title = '';
  message = '';
  emailsCsv = '';
  recurrenceSeconds = 0;
  includeEnrolledStudents = true;

  ngOnInit(): void {
    this.loadTasks();
    this.loadEnrolledStudents();
  }

  loadTasks(): void {
    this.http
      .get<ScheduledTaskDto[]>(
        `/api/v1/notifications/schedules?courseId=${encodeURIComponent(this.courseId)}`,
      )
      .subscribe((list) => this.tasks.set(list));
  }

  private loadEnrolledStudents(): void {
    this.http
      .get<CourseGradebookSummary>(`/api/v1/courses/${encodeURIComponent(this.courseId)}/gradebook`)
      .subscribe({
        next: (gb) => this.enrolledStudentIds.set((gb.students || []).map((s) => s.userId)),
      });
  }

  schedule(): void {
    if (!this.runAtLocal || !this.title.trim()) return;
    this.submitting.set(true);

    const isoTimestamp = new Date(this.runAtLocal).toISOString();
    const recipientEmails = this.emailsCsv
      .split(',')
      .map((e) => e.trim())
      .filter((e) => e.length > 0);

    const recipientUserIds = this.includeEnrolledStudents ? this.enrolledStudentIds() : [];

    this.http
      .post<ScheduledTaskDto>('/api/v1/notifications/schedules', {
        courseId: this.courseId,
        taskType: this.taskType,
        title: this.title.trim(),
        message: this.message.trim(),
        actionUrl: `/live/course-${this.courseId}`,
        recipientEmails,
        recipientUserIds,
        runAtIso: isoTimestamp,
        recurrenceIntervalSeconds: this.recurrenceSeconds,
      })
      .subscribe({
        next: (created) => {
          this.tasks.update((list) => [created, ...list]);
          this.title = '';
          this.message = '';
          this.submitting.set(false);
        },
        error: () => this.submitting.set(false),
      });
  }

  cancelTask(taskId: string): void {
    this.http
      .delete(`/api/v1/notifications/schedules/${encodeURIComponent(taskId)}`)
      .subscribe(() => {
        this.tasks.update((list) =>
          list.map((t) => (t.id === taskId ? { ...t, status: 'CANCELLED' } : t)),
        );
      });
  }
}
