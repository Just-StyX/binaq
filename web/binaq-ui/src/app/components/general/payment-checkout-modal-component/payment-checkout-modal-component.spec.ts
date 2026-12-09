import { ComponentFixture, TestBed } from '@angular/core/testing';
import { PaymentCheckoutModalComponent } from './payment-checkout-modal-component';

describe('PaymentCheckoutModalComponent', () => {
  let component: PaymentCheckoutModalComponent;
  let fixture: ComponentFixture<PaymentCheckoutModalComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [PaymentCheckoutModalComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(PaymentCheckoutModalComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
