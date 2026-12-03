import { Directive, ElementRef, inject, OnInit } from '@angular/core';

@Directive({
  selector: '[binaqCurrentYear]',
  standalone: true,
})
export class CurrentYearDirective implements OnInit {
  private readonly el = inject(ElementRef<HTMLElement>);

  ngOnInit(): void {
    this.el.nativeElement.textContent = String(new Date().getFullYear());
  }
}
