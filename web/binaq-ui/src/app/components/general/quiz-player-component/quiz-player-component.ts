import { CommonModule } from '@angular/common';
import { Component, EventEmitter, Input, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { RichLessonRendererComponent } from '../rich-lesson-renderer-component/rich-lesson-renderer-component';
import { QuizQuestionDto } from '../../binaq-utils/core/quiz.model';

@Component({
  imports: [CommonModule, FormsModule, RouterLink, RichLessonRendererComponent],
  selector: 'binaq-quiz-player-component',
  styleUrl: './quiz-player-component.css',
  templateUrl: './quiz-player-component.html',
})
export class QuizPlayerComponent {
  @Input({ required: true }) questions: QuizQuestionDto[] = [];
  @Input() lastScore: number | null = null;
  @Output() scoreSubmitted = new EventEmitter<number>();

  readonly selectedOptions = signal<Record<string, string[]>>({});
  readonly openAnswers = signal<Record<string, string>>({});
  readonly submitted = signal(false);
  readonly computedScore = signal<number | null>(null);
  readonly questionResults = signal<Record<string, boolean>>({});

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

    let correctCount = 0;
    const results: Record<string, boolean> = {};

    for (const q of this.questions) {
      let isRight = false;

      if (q.questionType === 'OPEN_ENDED') {
        const userAns = (this.openAnswers()[q.id] ?? '').trim().toLowerCase();
        const expected = (q.expectedAnswer ?? '').trim().toLowerCase();
        isRight = expected.length === 0 ? userAns.length > 0 : userAns.includes(expected);
      } else {
        const chosen = [...(this.selectedOptions()[q.id] ?? [])].sort();
        const expected = q.options
          .filter((o) => o.isCorrect)
          .map((o) => o.id)
          .sort();
        isRight =
          chosen.length === expected.length &&
          chosen.every((val, idx) => val === expected[idx]);
      }

      results[q.id] = isRight;
      if (isRight) correctCount++;
    }

    const scorePct = Math.round((correctCount / this.questions.length) * 1000) / 10;

    this.questionResults.set(results);
    this.computedScore.set(scorePct);
    this.submitted.set(true);
    this.scoreSubmitted.emit(scorePct);
}
  resetQuiz(): void {
    this.selectedOptions.set({});
    this.openAnswers.set({});
    this.questionResults.set({});
    this.computedScore.set(null);
    this.submitted.set(false);
  }
}
