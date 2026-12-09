import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import {
  Component,
  EventEmitter,
  inject,
  Input,
  OnChanges,
  Output,
  signal,
  SimpleChanges,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { RichLessonRendererComponent } from '../rich-lesson-renderer-component/rich-lesson-renderer-component';
import { QuizQuestionDto } from '../../binaq-utils/core/quiz.model';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';

export interface QuizAnswerEntryDto {
  questionId: string;
  promptMarkdown: string;
  questionType: string;
  selectedOptionIds: string[];
  openAnswerText: string;
  isCorrect: boolean;
  pointsAwarded: number;
}

export interface QuizAttemptDto {
  id: string;
  courseId: string;
  lessonId: string;
  userId: string;
  studentName: string;
  scorePct: number;
  status: 'GRADED' | 'NEEDS_REVIEW' | string;
  answers: QuizAnswerEntryDto[];
  instructorFeedback: string;
  submittedAt: string;
  gradedAt: string;
}

@Component({
  imports: [CommonModule, FormsModule, RouterLink, RichLessonRendererComponent],
  selector: 'binaq-quiz-player-component',
  styleUrl: './quiz-player-component.css',
  templateUrl: './quiz-player-component.html',
})
export class QuizPlayerComponent implements OnChanges {
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  @Input({ required: true }) questions: QuizQuestionDto[] = [];
  @Input() courseId = '';
  @Input() lessonId = '';
  @Input() lastScore: number | null = null;
  @Output() scoreSubmitted = new EventEmitter<number>();

  readonly activeTab = signal<'quiz' | 'history' | 'review'>('quiz');
  readonly selectedOptions = signal<Record<string, string[]>>({});
  readonly openAnswers = signal<Record<string, string>>({});
  readonly submitted = signal(false);
  readonly submitting = signal(false);
  readonly computedScore = signal<number | null>(null);
  readonly questionResults = signal<Record<string, boolean>>({});

  readonly myAttempts = signal<QuizAttemptDto[]>([]);
  readonly allStudentAttempts = signal<QuizAttemptDto[]>([]);
  readonly gradingAttemptId = signal<string | null>(null);
  readonly savingGrade = signal(false);

  gradingAnswersDraft: QuizAnswerEntryDto[] = [];
  gradingFeedbackDraft = '';

  ngOnChanges(changes: SimpleChanges): void {
    if ((changes['lessonId'] || changes['courseId']) && this.courseId && this.lessonId) {
      this.resetQuiz();
      this.loadAttempts();
    }
  }

  loadAttempts(): void {
    if (!this.courseId || !this.lessonId) return;

    const baseUrl = `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/attempts`;

    this.http.get<QuizAttemptDto[]>(baseUrl).subscribe({
      next: (list) => this.myAttempts.set(list),
    });

    if (this.auth.canAuthor()) {
      this.http.get<QuizAttemptDto[]>(`${baseUrl}?allStudents=true`).subscribe({
        next: (list) => this.allStudentAttempts.set(list),
      });
    }
  }

  isOptionSelected(questionId: string, optionId: string): boolean {
    return (this.selectedOptions()[questionId] ?? []).includes(optionId);
  }

  selectSingleOption(questionId: string, optionId: string): void {
    this.selectedOptions.update((prev) => ({ ...prev, [questionId]: [optionId] }));
  }

  toggleMultiOption(questionId: string, optionId: string): void {
    this.selectedOptions.update((prev) => {
      const current = prev[questionId] ?? [];
      const next = current.includes(optionId)
        ? current.filter((id) => id !== optionId)
        : [...current, optionId];
      return { ...prev, [questionId]: next };
    });
  }

  setOpenAnswer(questionId: string, text: string): void {
    this.openAnswers.update((prev) => ({ ...prev, [questionId]: text }));
  }

  getOptionCardClass(q: QuizQuestionDto, optionId: string, isCorrect: boolean): string {
    const selected = this.isOptionSelected(q.id, optionId);
    if (!this.submitted()) {
      return selected
        ? 'border-indigo-500 bg-indigo-50/50 ring-1 ring-indigo-500'
        : 'border-slate-200 bg-white hover:border-slate-300';
    }
    if (isCorrect) {
      return 'border-emerald-500 bg-emerald-50/60';
    }
    if (selected && !isCorrect) {
      return 'border-rose-500 bg-rose-50/60';
    }
    return 'border-slate-200 bg-slate-50 opacity-75';
  }

  submitQuiz(): void {
    if (this.questions.length === 0) return;

    let pointsSum = 0;
    let hasOpenEnded = false;
    const results: Record<string, boolean> = {};
    const answerEntries: QuizAnswerEntryDto[] = [];

    for (const q of this.questions) {
      let isRight = false;
      const chosenOptions = this.selectedOptions()[q.id] ?? [];
      const openText = (this.openAnswers()[q.id] ?? '').trim();

      if (q.questionType === 'OPEN_ENDED') {
        hasOpenEnded = true;
        const expected = (q.expectedAnswer ?? '').trim().toLowerCase();
        isRight =
          expected.length === 0 ? openText.length > 0 : openText.toLowerCase().includes(expected);
      } else {
        const chosen = [...chosenOptions].sort();
        const expected = q.options
          .filter((o) => o.isCorrect)
          .map((o) => o.id)
          .sort();
        isRight =
          chosen.length === expected.length && chosen.every((val, idx) => val === expected[idx]);
      }

      const pts = isRight ? 1.0 : 0.0;
      results[q.id] = isRight;
      pointsSum += pts;

      answerEntries.push({
        questionId: q.id,
        promptMarkdown: q.promptMarkdown,
        questionType: q.questionType,
        selectedOptionIds: chosenOptions,
        openAnswerText: openText,
        isCorrect: isRight,
        pointsAwarded: pts,
      });
    }

    const scorePct = Math.round((pointsSum / this.questions.length) * 1000) / 10;

    this.questionResults.set(results);
    this.computedScore.set(scorePct);
    this.submitted.set(true);

    if (this.courseId && this.lessonId) {
      this.submitting.set(true);
      this.http
        .post<QuizAttemptDto>(
          `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/attempts`,
          {
            scorePct,
            hasOpenEnded,
            answers: answerEntries,
          },
        )
        .subscribe({
          next: () => {
            this.submitting.set(false);
            this.loadAttempts();
            this.scoreSubmitted.emit(scorePct);
          },
          error: () => {
            this.submitting.set(false);
            this.scoreSubmitted.emit(scorePct);
          },
        });
    } else {
      this.scoreSubmitted.emit(scorePct);
    }
  }

  resetQuiz(): void {
    this.selectedOptions.set({});
    this.openAnswers.set({});
    this.questionResults.set({});
    this.computedScore.set(null);
    this.submitted.set(false);
    this.activeTab.set('quiz');
  }

  // --- Instructor Manual Grading ---

  openGradingDrawer(attempt: QuizAttemptDto): void {
    this.gradingAttemptId.set(attempt.id);
    this.gradingAnswersDraft = attempt.answers.map((a) => ({ ...a }));
    this.gradingFeedbackDraft = attempt.instructorFeedback || '';
  }

  setAnswerCredit(ans: QuizAnswerEntryDto, points: number): void {
    ans.pointsAwarded = points;
    ans.isCorrect = points >= 0.5;
  }

  get draftTotalScorePct(): number {
    if (this.gradingAnswersDraft.length === 0) return 0;
    const sum = this.gradingAnswersDraft.reduce((acc, a) => acc + (a.pointsAwarded ?? 0), 0);
    return Math.round((sum / this.gradingAnswersDraft.length) * 1000) / 10;
  }

  getQuestionById(questionId: string): QuizQuestionDto | undefined {
    return this.questions.find((q) => q.id === questionId);
  }

  isAttemptOptionSelected(ans: QuizAnswerEntryDto, optionId: string): boolean {
    return (ans.selectedOptionIds ?? []).includes(optionId);
  }

  saveManualGrade(attemptId: string): void {
    if (!this.courseId || !this.lessonId) return;
    this.savingGrade.set(true);

    this.http
      .put<QuizAttemptDto>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/lessons/${encodeURIComponent(this.lessonId)}/attempts/${encodeURIComponent(attemptId)}/grade`,
        {
          updatedScorePct: this.draftTotalScorePct,
          instructorFeedback: this.gradingFeedbackDraft.trim(),
          gradedAnswers: this.gradingAnswersDraft,
        },
      )
      .subscribe({
        next: () => {
          this.savingGrade.set(false);
          this.gradingAttemptId.set(null);
          this.loadAttempts();
        },
        error: () => this.savingGrade.set(false),
      });
  }
}
