import { CommonModule } from '@angular/common';
import { Component, inject, OnInit } from '@angular/core';
import { FooterComponent } from '../footer-component/footer-component';
import { RouterLink } from '@angular/router';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';

@Component({
  imports: [CommonModule, RouterLink, FooterComponent],
  selector: 'binaq-landing-page-component',
  styleUrl: './landing-page-component.css',
  templateUrl: './landing-page-component.html',
})
export class LandingPageComponent implements OnInit {
  readonly auth = inject(AuthStateService);

  ngOnInit(): void {
    this.auth.loadProfile();
  }

  signIn(): void {
    window.location.href = '/oauth2/authorization/keycloak';
  }
}
