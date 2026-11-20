import { CanActivateFn } from '@angular/router';
import { tap } from 'rxjs/internal/operators/tap';
import { AuthStateService } from '../core/services/auth-state-service';
import { inject } from '@angular/core';

export const authGuard: CanActivateFn = (route, state) => {
  const auth = inject(AuthStateService);

  return auth.ensureAuthenticated().pipe(
    tap((authenticated) => {
      if (!authenticated) {
        window.location.href = '/oauth2/authorization/keycloak';
      }
    }),
  );
};
