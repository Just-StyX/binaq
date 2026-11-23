import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject, OnDestroy, OnInit, signal } from '@angular/core';
import { Router } from '@angular/router';

export interface NotificationDto {
  id: string;
  eventType: string;
  title: string;
  message: string;
  actionUrl: string;
  isRead: boolean;
  createdAt: string;
}

interface NotificationFeedDto {
  notifications: NotificationDto[];
  unreadCount: number;
}

@Component({
  imports: [CommonModule],
  selector: 'binaq-notification-bell-component',
  styleUrl: './notification-bell-component.css',
  templateUrl: './notification-bell-component.html',
})
export class NotificationBellComponent implements OnInit, OnDestroy {
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);

  readonly isOpen = signal(false);
  readonly notifications = signal<NotificationDto[]>([]);
  readonly unreadCount = signal(0);
  readonly emailEnabled = signal(true);
  readonly savingPrefs = signal(false);

  private eventSource?: EventSource;

  ngOnInit(): void {
    this.fetchNotifications();
    this.connectSse();
  }

  ngOnDestroy(): void {
    this.eventSource?.close();
  }

  toggleOpen(): void {
    this.isOpen.update((v) => !v);
  }

  toggleEmailAlerts(): void {
    const nextVal = !this.emailEnabled();
    this.savingPrefs.set(true);

    this.http
      .put('/api/v1/notifications/preferences', {
        emailEnabled: nextVal,
        weeklyDigestEnabled: nextVal,
      })
      .subscribe({
        next: () => {
          this.emailEnabled.set(nextVal);
          this.savingPrefs.set(false);
        },
        error: () => this.savingPrefs.set(false),
      });
  }

  fetchNotifications(): void {
    this.http.get<NotificationFeedDto>('/api/v1/notifications?limit=25').subscribe({
      next: (feed) => {
        this.notifications.set(feed.notifications);
        this.unreadCount.set(feed.unreadCount);
      },
    });
  }

  private connectSse(): void {
    this.eventSource = new EventSource('/api/v1/notifications/stream');

    this.eventSource.addEventListener('notification', (event: MessageEvent) => {
      const incoming: NotificationDto = JSON.parse(event.data);
      this.notifications.update((list) => [incoming, ...list]);
      this.unreadCount.update((c) => c + 1);
    });

    this.eventSource.onerror = () => {
      this.http.get<{ isAuthenticated: boolean }>('/api/me').subscribe({
        next: (me) => {
          if (!me.isAuthenticated) {
            this.eventSource?.close();
          }
        },
        error: () => this.eventSource?.close(),
      });
    };
  }

  openNotification(n: NotificationDto): void {
    if (!n.isRead) {
      this.http.put(`/api/v1/notifications/${encodeURIComponent(n.id)}/read`, {}).subscribe();
      this.notifications.update((list) =>
        list.map((item) => (item.id === n.id ? { ...item, isRead: true } : item)),
      );
      this.unreadCount.update((c) => Math.max(0, c - 1));
    }
    this.isOpen.set(false);
    if (n.actionUrl) {
      this.router.navigateByUrl(n.actionUrl);
    }
  }

  markAllRead(): void {
    this.http.put('/api/v1/notifications/read-all', {}).subscribe(() => {
      this.notifications.update((list) => list.map((n) => ({ ...n, isRead: true })));
      this.unreadCount.set(0);
    });
  }
}
