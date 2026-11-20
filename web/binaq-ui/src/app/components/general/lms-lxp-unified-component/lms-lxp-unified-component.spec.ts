import { ComponentFixture, TestBed } from '@angular/core/testing';
import { LmsLxpUnifiedComponent } from './lms-lxp-unified-component';

describe('LmsLxpUnifiedComponent', () => {
  let component: LmsLxpUnifiedComponent;
  let fixture: ComponentFixture<LmsLxpUnifiedComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [LmsLxpUnifiedComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(LmsLxpUnifiedComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
