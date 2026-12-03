import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { FooterComponent } from '../footer-component/footer-component';
import { DashboardResponse, DashboardService } from '../../binaq-utils/core/services/dashboard-service';
import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Router, RouterLink } from '@angular/router';
import { UploadModalComponent } from '../upload-modal-component/upload-modal-component';
import { CreateCourseModalComponent } from '../create-course-modal-component/create-course-modal-component';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';
import { FormsModule } from '@angular/forms';
import { StudentPerformanceComponent } from '../student-performance-component/student-performance-component';
import { PlatformAnalyticsComponent } from '../platform-analytics-component/platform-analytics-component';
import { NotificationBellComponent } from '../notification-bell-component/notification-bell-component';

@Component({
  imports: [CommonModule, RouterLink, FormsModule, UploadModalComponent, CreateCourseModalComponent, StudentPerformanceComponent, PlatformAnalyticsComponent, NotificationBellComponent, FooterComponent],
  selector: 'binaq-lms-lxp-unified-component',
  styleUrl: './lms-lxp-unified-component.css',
  templateUrl: './lms-lxp-unified-component.html',
})
export class LmsLxpUnifiedComponent implements OnInit {
  private readonly dashboardService = inject(DashboardService);
  private readonly router = inject(Router);
  readonly auth = inject(AuthStateService);

  readonly authenticated = computed(() => this.auth.isAuthenticated());
  readonly showCreateCourseModal = signal(false);
  readonly showUploadModal = signal(false);
  readonly loading = signal(true);
  readonly data = signal<DashboardResponse | null>(null);

  ngOnInit(): void {
    this.auth.loadProfile();

    this.dashboardService.getLearnerDashboard().subscribe({
      next: (res) => {
        this.data.set(res);
        this.loading.set(false);
      },
      error: () => this.loading.set(false),
    });
  }

  joinRoomCode = '';

  joinRoomByCode(): void {
    const trimmed = this.joinRoomCode.trim();
    if (!trimmed) return;
    // Accept either a raw room code ("live-abc123") or a full pasted invite URL
    const sessionId = trimmed.includes('/live/')
      ? trimmed.split('/live/').pop()!.split('?')[0]
      : trimmed;
    this.router.navigate(['/live', sessionId]);
  }

  startNewLiveClass(courseTitle?: string): void {
    const slug = (courseTitle || 'live')
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, '-')
      .replace(/(^-|-$)/g, '')
      .slice(0, 20);
    const randomCode = Math.random().toString(36).substring(2, 8);
    const sessionId = `${slug || 'class'}-${randomCode}`;
    this.router.navigate(['/live', sessionId]);
  }

  onCourseCreated(): void {
    this.showCreateCourseModal.set(false);
    setTimeout(() => this.ngOnInit(), 800);
  }

  signOut(): void {
    window.location.href = '/logout';
  }

  signIn(): void {
    window.location.href = '/oauth2/authorization/keycloak';
  }

  onContentUploaded(): void {
    this.showUploadModal.set(false);
    // Refresh dashboard feed after a short pause for RabbitMQ -> pgvector indexing
    setTimeout(() => this.ngOnInit(), 1000);
  }
}
