import { Routes } from '@angular/router';
import { authGuard } from './components/binaq-utils/auth/auth-guard';

export const routes: Routes = [
  {
    path: '',
    loadComponent: () =>
      import('./components/general/landing-page-component/landing-page-component').then(
        (m) => m.LandingPageComponent,
      ),
  },
  {
    path: 'dashboard',
    loadComponent: () =>
      import('./components/general/lms-lxp-unified-component/lms-lxp-unified-component').then(
        (m) => m.LmsLxpUnifiedComponent,
      ),
    canActivate: [authGuard],
  },
  {
    path: 'watch/:mediaId',
    loadComponent: () =>
      import('./components/general/watch-media-component/watch-media-component').then(
        (m) => m.WatchMediaComponent,
      ),
    canActivate: [authGuard],
  },
  {
    path: 'live/:sessionId',
    loadComponent: () =>
      import('./components/general/live-classroom-component/live-classroom-component').then(
        (m) => m.LiveClassroomComponent,
      ),
    canActivate: [authGuard],
  },
  {
    path: 'courses/:courseId',
    loadComponent: () =>
      import('./components/general/course-detail-component/course-detail-component').then(
        (m) => m.CourseDetailComponent,
      ),
    canActivate: [authGuard],
  },
  {
    path: 'courses',
    loadComponent: () =>
      import('./components/general/course-catalog-component/course-catalog-component').then(
        (m) => m.CourseCatalogComponent,
      ),
    canActivate: [authGuard],
  },

  { path: '**', redirectTo: '' },
];
