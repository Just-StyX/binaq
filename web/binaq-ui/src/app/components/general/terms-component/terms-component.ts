import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { FooterComponent } from '../footer-component/footer-component';

@Component({
  imports: [RouterLink, FooterComponent],
  selector: 'binaq-terms-component',
  styleUrl: './terms-component.css',
  templateUrl: './terms-component.html',
})
export class TermsComponent {}
