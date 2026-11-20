import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CourseGradeBookModalComponent } from './course-grade-book-modal-component';

describe('CourseGradeBookModalComponent', () => {
  let component: CourseGradeBookModalComponent;
  let fixture: ComponentFixture<CourseGradeBookModalComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CourseGradeBookModalComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(CourseGradeBookModalComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
