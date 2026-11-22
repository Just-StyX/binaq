import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, OnInit, signal } from '@angular/core';

interface DailyMetricDto {
  date: string;
  activeLearners: number;
  lessonsCompleted: number;
  quizzesSubmitted: number;
  watchMinutes: number;
}

interface PlatformAnalyticsDto {
  totalActiveLearners: number;
  totalLessonsCompleted: number;
  totalQuizzesSubmitted: number;
  averageQuizScore: number;
  totalWatchMinutes: number;
  dailySeries: DailyMetricDto[];
}

@Component({
  imports: [CommonModule],
  selector: 'binaq-platform-analytics-component',
  styleUrl: './platform-analytics-component.css',
  templateUrl: './platform-analytics-component.html',
})
export class PlatformAnalyticsComponent implements OnInit {
  private readonly http = inject(HttpClient);
  readonly Math = Math;
  readonly data = signal<PlatformAnalyticsDto | null>(null);

  ngOnInit(): void {
    this.http.get<PlatformAnalyticsDto>('/api/v1/analytics/overview?days=14').subscribe({
      next: (res) => this.data.set(res),
    });
  }
}
