import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CurrentYearDirective } from '../../binaq-utils/core/directives/current-year.directive';

@Component({
  selector: 'binaq-footer-component',
  standalone: true,
  imports: [RouterLink, CurrentYearDirective],
  template: `
    <footer class="border-t border-slate-200 bg-white px-6 py-8">
      <div
        class="mx-auto flex max-w-7xl flex-col items-center justify-between gap-4 text-xs text-slate-500 sm:flex-row"
      >
        <span
          >&copy; <span binaqCurrentYear></span> Binaq Learning Experience &amp; Media
          Platform</span
        >
        <div class="flex flex-wrap items-center gap-6 font-medium text-slate-600">
          <a routerLink="/playground" class="transition hover:text-indigo-600">STEM Playground</a>
          <a routerLink="/contact" class="transition hover:text-indigo-600">Contact Us</a>
          <a routerLink="/terms" class="transition hover:text-indigo-600">Terms of Use</a>
          <a routerLink="/blog" class="transition hover:text-indigo-600">Binaq Journal</a>
        </div>
      </div>
    </footer>
  `,
})
export class FooterComponent {}
