import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ScheduleReminderModalComponent } from './schedule-reminder-modal-component';

describe('ScheduleReminderModalComponent', () => {
  let component: ScheduleReminderModalComponent;
  let fixture: ComponentFixture<ScheduleReminderModalComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ScheduleReminderModalComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(ScheduleReminderModalComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
