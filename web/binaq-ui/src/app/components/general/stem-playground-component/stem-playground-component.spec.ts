import { ComponentFixture, TestBed } from '@angular/core/testing';
import { StemPlaygroundComponent } from './stem-playground-component';

describe('StemPlaygroundComponent', () => {
  let component: StemPlaygroundComponent;
  let fixture: ComponentFixture<StemPlaygroundComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [StemPlaygroundComponent],
    }).compileComponents();

    fixture = TestBed.createComponent(StemPlaygroundComponent);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });
});
