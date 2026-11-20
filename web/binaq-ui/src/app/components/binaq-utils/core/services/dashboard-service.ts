import { Service, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';

export interface EnrollmentDto {
  courseId: string;
  courseTitle: string;
  status: 'ACTIVE' | 'COMPLETED' | 'OVERDUE';
  completionPercentage: number;
  dueDateIso?: string;
}

export interface LearningItemDto {
  itemId: string;
  title: string;
  sourceType: string;
  externalUrl?: string;
  lmsCourseId?: string;
  mediaId?: string;
  skillTags: string[];
  relevanceScore: number;
}

export interface DashboardResponse {
  enrollmentDtoList: EnrollmentDto[];
  learningItemDtoList: LearningItemDto[];
}

@Service()
export class DashboardService {
  private readonly http = inject(HttpClient);

  getLearnerDashboard(): Observable<DashboardResponse> {
    return this.http.get<DashboardResponse>('/api/v1/dashboard');
  }
}
