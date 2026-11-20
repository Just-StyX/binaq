import { ComponentFixture, TestBed } from '@angular/core/testing';
import { InlineHlsPlayerComponent } from './inline-hls-player-component';

describe('InlineHlsPlayerComponent', () => {
  let component: InlineHlsPlayerComponent;
  let fixture: ComponentFixture<InlineHlsPlayerComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [InlineHlsPlayerComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(InlineHlsPlayerComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
