import { ComponentFixture, TestBed } from '@angular/core/testing';
import { RichLessonRendererComponent } from './rich-lesson-renderer-component';

describe('RichLessonRendererComponent', () => {
  let component: RichLessonRendererComponent;
  let fixture: ComponentFixture<RichLessonRendererComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [RichLessonRendererComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(RichLessonRendererComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
