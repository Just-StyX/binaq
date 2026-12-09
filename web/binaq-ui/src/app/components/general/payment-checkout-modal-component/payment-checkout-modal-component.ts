import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, EventEmitter, inject, Input, Output, signal } from '@angular/core';

export interface CheckoutSessionResponse {
  orderId: string;
  itemType: string;
  itemTitle: string;
  billingInterval: string;
  amountCents: number;
  currency: string;
  provider: string;
  checkoutUrl: string;
  sandboxMode: boolean;
}

@Component({
  imports: [CommonModule],
  selector: 'binaq-payment-checkout-modal-component',
  styleUrl: './payment-checkout-modal-component.css',
  templateUrl: './payment-checkout-modal-component.html',
})
export class PaymentCheckoutModalComponent {
  private readonly http = inject(HttpClient);

  @Input({ required: true }) itemType:
    'COURSE_ONE_TIME' | 'COURSE_SUBSCRIPTION' | 'OFFICE_HOUR_SLOT' = 'COURSE_ONE_TIME';
  @Input() courseId = '';
  @Input() slotId = '';
  @Input() agenda = '';
  @Input({ required: true }) itemTitle = '';
  @Input() subtitle = '';
  @Input() billingInterval = '';
  @Input({ required: true }) amountCents = 0;
  @Input() currency = 'USD';

  @Output() close = new EventEmitter<void>();
  @Output() completed = new EventEmitter<Record<string, unknown>>();

  readonly selectedProvider = signal<'STRIPE' | 'APPLE_PAY' | 'GOOGLE_PAY' | 'PAYPAL'>('STRIPE');
  readonly processing = signal(false);
  readonly errorMsg = signal('');
  readonly sandboxSession = signal<CheckoutSessionResponse | null>(null);

  providerLabel(): string {
    switch (this.selectedProvider()) {
      case 'APPLE_PAY':
        return 'Apple Pay';
      case 'GOOGLE_PAY':
        return 'Google Pay';
      case 'PAYPAL':
        return 'PayPal';
      default:
        return 'Stripe';
    }
  }

  formatInterval(interval: string): string {
    switch (interval) {
      case 'MONTHLY':
        return 'month';
      case 'QUARTERLY':
        return 'quarter (3 mos)';
      case 'SEMI_ANNUAL':
        return '6 months';
      case 'YEARLY':
        return 'year';
      default:
        return interval.toLowerCase();
    }
  }

  startCheckout(): void {
    this.processing.set(true);
    this.errorMsg.set('');

    this.http
      .post<CheckoutSessionResponse>('/api/v1/payments/checkout', {
        itemType: this.itemType,
        courseId: this.courseId,
        slotId: this.slotId,
        provider: this.selectedProvider(),
        agenda: this.agenda,
      })
      .subscribe({
        next: (session) => {
          this.processing.set(false);
          if (session.sandboxMode || !session.checkoutUrl) {
            this.sandboxSession.set(session);
          } else {
            window.location.href = session.checkoutUrl;
          }
        },
        error: (err) => {
          this.processing.set(false);
          this.errorMsg.set(err?.error?.message || 'Unable to initialize payment session.');
        },
      });
  }

  completeSandbox(): void {
    const session = this.sandboxSession();
    if (!session) return;
    this.processing.set(true);

    this.http
      .post<Record<string, unknown>>(
        `/api/v1/payments/checkout/${encodeURIComponent(session.orderId)}/sandbox-complete`,
        {},
      )
      .subscribe({
        next: (res) => {
          this.processing.set(false);
          this.completed.emit(res);
        },
        error: (err) => {
          this.processing.set(false);
          this.errorMsg.set(err?.error?.message || 'Sandbox confirmation failed.');
        },
      });
  }
}
