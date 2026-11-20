import { HttpInterceptorFn } from '@angular/common/http';
import { throwError } from 'rxjs/internal/observable/throwError';
import { catchError } from 'rxjs/internal/operators/catchError';

export const binaqAuthInterceptor: HttpInterceptorFn = (req, next) => {
  const withCreds = req.clone({ withCredentials: true });
  return next(withCreds).pipe(
    catchError((err) => {
      if (err.status === 401) {
        window.location.href = '/oauth2/authorization/keycloak';
      }
      return throwError(() => err);
    }),
  );
};
