import { HttpClient } from '@angular/common/http';
import { computed, inject, Service, signal } from '@angular/core';
import { catchError, map, Observable, of, tap } from 'rxjs';

export interface CurrentUserDto {
  userId: string;
  username: string;
  roles: string[];
  canAuthor: boolean;
  isAuthenticated: boolean;
}

@Service()
export class AuthStateService {
  private loaded = false;
  private readonly http = inject(HttpClient);

  readonly user = signal<CurrentUserDto>({
    userId: '',
    username: 'Learner',
    roles: ['STUDENT'],
    canAuthor: false,
    isAuthenticated: false,
  });

  readonly canAuthor = computed(() => this.user().canAuthor);
  readonly username = computed(() => {
    const name = this.user().username;
    return name ? name.charAt(0).toUpperCase() + name.slice(1) : '';
  });
  readonly userId = computed(() => this.user().userId);
  readonly roles = computed(() => this.user().roles);
  readonly isAuthenticated = computed(() => this.user().isAuthenticated);

  ensureAuthenticated(): Observable<boolean> {
    if (this.loaded) {
      return of(this.user().isAuthenticated);
    }

    return this.http.get<CurrentUserDto>('/api/me').pipe(
      tap((profile) => {
        this.user.set(profile);
        this.loaded = true;
      }),
      map((profile) => profile.isAuthenticated),
      catchError(() => {
        this.loaded = true;
        return of(false);
      }),
    );
  }

  loadProfile(): void {
    this.ensureAuthenticated().subscribe();
  }
}
