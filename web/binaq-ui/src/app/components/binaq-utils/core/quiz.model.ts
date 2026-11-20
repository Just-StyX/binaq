export type QuizQuestionType = 'SINGLE_CHOICE' | 'MULTI_CHOICE' | 'OPEN_ENDED';

export interface QuizOptionDto {
  id: string;
  text: string;
  imageUrl: string;
  isCorrect: boolean;
}

export interface QuizQuestionDto {
  id: string;
  promptMarkdown: string;
  questionType: QuizQuestionType;
  imageUrl: string;
  mediaId: string;
  options: QuizOptionDto[];
  expectedAnswer: string;
}
