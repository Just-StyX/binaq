import { ComponentFixture, TestBed } from '@angular/core/testing';
import { LessonDiscussionComponent } from './lesson-discussion-component';

describe('LessonDiscussionComponent', () => {
  let component: LessonDiscussionComponent;
  let fixture: ComponentFixture<LessonDiscussionComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [LessonDiscussionComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(LessonDiscussionComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
