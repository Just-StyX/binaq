import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, Input, OnChanges, signal, SimpleChanges } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';

export interface LessonCommentDto {
  id: string;
  lessonId: string;
  parentId: string;
  userId: string;
  authorName: string;
  authorRole: string;
  body: string;
  isResolved: boolean;
  createdAt: string;
}

@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-lesson-discussion-component',
  styleUrl: './lesson-discussion-component.css',
  templateUrl: './lesson-discussion-component.html',
})
export class LessonDiscussionComponent implements OnChanges {
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  @Input({ required: true }) courseId = '';
  @Input({ required: true }) lessonId = '';

  readonly loading = signal(false);
  readonly posting = signal(false);
  readonly comments = signal<LessonCommentDto[]>([]);
  readonly replyingToId = signal<string | null>(null);

  newCommentBody = '';
  replyDraft = '';

  readonly topLevelComments = computed(() => this.comments().filter((c) => !c.parentId));

  ngOnChanges(changes: SimpleChanges): void {
    if ((changes['lessonId'] || changes['courseId']) && this.courseId && this.lessonId) {
      this.loadComments();
    }
  }

  repliesFor(parentId: string): LessonCommentDto[] {
    return this.comments().filter((c) => c.parentId === parentId);
  }

  loadComments(): void {
    this.loading.set(true);
    this.http
      .get<LessonCommentDto[]>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/comments`,
      )
      .subscribe({
        next: (list) => {
          this.comments.set(list);
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      });
  }

  postComment(): void {
    if (!this.newCommentBody.trim()) return;
    this.posting.set(true);
    this.http
      .post<LessonCommentDto>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/comments`,
        { parentId: '', body: this.newCommentBody.trim() },
      )
      .subscribe({
        next: (created) => {
          this.comments.update((list) => [...list, created]);
          this.newCommentBody = '';
          this.posting.set(false);
        },
        error: () => this.posting.set(false),
      });
  }
  startReply(commentId: string): void {
    this.replyingToId.set(commentId);
    this.replyDraft = '';
  }
  postReply(parentId: string): void {
    if (!this.replyDraft.trim()) return;
    this.posting.set(true);
    this.http
      .post<LessonCommentDto>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/comments`,
        { parentId, body: this.replyDraft.trim() },
      )
      .subscribe({
        next: (created) => {
          this.comments.update((list) => [...list, created]);
          this.replyDraft = '';
          this.replyingToId.set(null);
          this.posting.set(false);
        },
        error: () => this.posting.set(false),
      });
  }
  toggleResolved(comment: LessonCommentDto): void {
    const nextState = !comment.isResolved;
    this.http
      .put(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/comments/${encodeURIComponent(comment.id)}/resolve`,
        { isResolved: nextState },
      )
      .subscribe({
        next: () => {
          this.comments.update((list) =>
            list.map((c) => (c.id === comment.id ? { ...c, isResolved: nextState } : c)),
          );
        },
      });
  }
  deleteComment(commentId: string): void {
    this.http
      .delete(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/comments/${encodeURIComponent(commentId)}`,
      )
      .subscribe({
        next: () => {
          this.comments.update((list) =>
            list.filter((c) => c.id !== commentId && c.parentId !== commentId),
          );
        },
      });
  }
  formatDate(iso: string): string {
    if (!iso) return '';
    return new Date(iso).toLocaleString(undefined, {
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
    });
  }
}
