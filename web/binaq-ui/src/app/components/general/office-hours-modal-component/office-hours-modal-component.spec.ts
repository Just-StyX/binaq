import { ComponentFixture, TestBed } from '@angular/core/testing';
import { OfficeHoursModalComponent } from './office-hours-modal-component';

describe('OfficeHoursModalComponent', () => {
  let component: OfficeHoursModalComponent;
  let fixture: ComponentFixture<OfficeHoursModalComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [OfficeHoursModalComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(OfficeHoursModalComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
