import { Component, EventEmitter, inject, Input, Output } from '@angular/core';
import { QuizOptionDto, QuizQuestionDto, QuizQuestionType } from '../../binaq-utils/core/quiz.model';
import { HttpClient } from '@angular/common/http';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';

@Component({
  imports: [CommonModule, FormsModule],
  selector: 'binaq-quiz-builder-component',
  styleUrl: './quiz-builder-component.css',
  templateUrl: './quiz-builder-component.html',
})
export class QuizBuilderComponent {
  private readonly http = inject(HttpClient);

  @Input({ required: true }) questions: QuizQuestionDto[] = [];
  @Output() questionsChange = new EventEmitter<QuizQuestionDto[]>();

  addQuestion(): void {
    const newQuestion: QuizQuestionDto = {
      id: crypto.randomUUID(),
      promptMarkdown: '',
      questionType: 'SINGLE_CHOICE',
      imageUrl: '',
      mediaId: '',
      expectedAnswer: '',
      options: [
        { id: crypto.randomUUID(), text: '', imageUrl: '', isCorrect: true },
        { id: crypto.randomUUID(), text: '', imageUrl: '', isCorrect: false },
      ],
    };
    this.questions = [...this.questions, newQuestion];
    this.questionsChange.emit(this.questions);
  }

  removeQuestion(index: number): void {
    this.questions = this.questions.filter((_, i) => i !== index);
    this.questionsChange.emit(this.questions);
  }

  onQuestionTypeChange(q: QuizQuestionDto, nextType: QuizQuestionType): void {
    q.questionType = nextType;
    if (nextType === 'SINGLE_CHOICE') {
      let foundFirst = false;
      for (const opt of q.options) {
        if (opt.isCorrect && !foundFirst) {
          foundFirst = true;
        } else {
          opt.isCorrect = false;
        }
      }
    }
    this.questionsChange.emit(this.questions);
  }

  addOption(q: QuizQuestionDto): void {
    q.options = [
      ...q.options,
      { id: crypto.randomUUID(), text: '', imageUrl: '', isCorrect: false },
    ];
    this.questionsChange.emit(this.questions);
  }

  removeOption(q: QuizQuestionDto, optIndex: number): void {
    q.options = q.options.filter((_, i) => i !== optIndex);
    this.questionsChange.emit(this.questions);
  }

  toggleCorrectOption(q: QuizQuestionDto, target: QuizOptionDto): void {
    if (q.questionType === 'SINGLE_CHOICE') {
      q.options.forEach((o) => (o.isCorrect = o.id === target.id));
    } else {
      target.isCorrect = !target.isCorrect;
    }
    this.questionsChange.emit(this.questions);
  }

  uploadQuestionImage(q: QuizQuestionDto, event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const formData = new FormData();
    formData.append('file', file);
    this.http.post<{ url: string }>('/api/v1/courses/attachments', formData).subscribe({
      next: (res) => {
        q.imageUrl = res.url;
        this.questionsChange.emit(this.questions);
      },
    });
  }
  uploadQuestionVideo(q: QuizQuestionDto, event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const formData = new FormData();
    formData.append('title', 'Quiz Question Video');
    formData.append('summary', 'Quiz media attachment');
    formData.append('skills', '');
    formData.append('file', file);
    this.http.post<{ mediaId: string }>('/api/v1/content/upload', formData).subscribe({
      next: (res) => {
        q.mediaId = res.mediaId;
        this.questionsChange.emit(this.questions);
      },
    });
  }
  uploadOptionImage(opt: QuizOptionDto, event: Event): void {
    const file = (event.target as HTMLInputElement).files?.[0];
    if (!file) return;
    const formData = new FormData();
    formData.append('file', file);
    this.http.post<{ url: string }>('/api/v1/courses/attachments', formData).subscribe({
      next: (res) => {
        opt.imageUrl = res.url;
        this.questionsChange.emit(this.questions);
      },
    });
  }
}
