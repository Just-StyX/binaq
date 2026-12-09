import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, EventEmitter, inject, Input, OnInit, Output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthStateService } from '../../binaq-utils/core/services/auth-state-service';
import { PaymentCheckoutModalComponent } from '../payment-checkout-modal-component/payment-checkout-modal-component';

export interface OfficeHourAppointmentDto {
  id: string;
  slotId: string;
  studentId: string;
  studentName: string;
  studentEmail: string;
  agenda: string;
  roomId: string;
  status: string;
  bookedAt: string;
}

export interface OfficeHourSlotDto {
  id: string;
  courseId: string;
  instructorId: string;
  instructorName: string;
  startsAt: string;
  endsAt: string;
  notes: string;
  isBooked: boolean;
  appointment: OfficeHourAppointmentDto | null;
  hourlyRateCents: number;
  slotPriceCents: number;
  currency: string;
}

@Component({
  imports: [CommonModule, FormsModule, RouterLink, PaymentCheckoutModalComponent],
  selector: 'binaq-office-hours-modal-component',
  styleUrl: './office-hours-modal-component.css',
  templateUrl: './office-hours-modal-component.html',
})
export class OfficeHoursModalComponent implements OnInit {
  private readonly http = inject(HttpClient);
  readonly auth = inject(AuthStateService);

  @Input({ required: true }) courseId = '';
  @Output() close = new EventEmitter<void>();

  readonly loading = signal(true);
  readonly slots = signal<OfficeHourSlotDto[]>([]);
  readonly creatingSlot = signal(false);
  readonly bookingSlotId = signal<string | null>(null);
  readonly bookingInProgress = signal(false);
  readonly checkoutSlot = signal<OfficeHourSlotDto | null>(null);
  readonly errorMsg = signal('');

  startsAtLocal = '';
  durationMinutes = 30;
  hourlyRateDollars = 0;
  slotNotes = '';
  bookingAgenda = '';

  ngOnInit(): void {
    this.loadSlots();
  }

  loadSlots(): void {
    this.loading.set(true);
    this.http
      .get<OfficeHourSlotDto[]>(`/api/v1/courses/${encodeURIComponent(this.courseId)}/office-hours`)
      .subscribe({
        next: (list) => {
          this.slots.set(list);
          this.loading.set(false);
        },
        error: () => this.loading.set(false),
      });
  }

  createSlot(): void {
    if (!this.startsAtLocal) return;
    this.creatingSlot.set(true);
    this.errorMsg.set('');

    const startDate = new Date(this.startsAtLocal);
    const endDate = new Date(startDate.getTime() + this.durationMinutes * 60_000);
    const hourlyRateCents = Math.max(0, Math.round((Number(this.hourlyRateDollars) || 0) * 100));

    this.http
      .post<OfficeHourSlotDto>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/office-hours`,
        {
          startsAtIso: startDate.toISOString(),
          endsAtIso: endDate.toISOString(),
          notes: this.slotNotes.trim(),
          hourlyRateCents,
          currency: 'USD',
        },
      )
      .subscribe({
        next: (created) => {
          this.slots.update((list) => [...list, created]);
          this.slotNotes = '';
          this.creatingSlot.set(false);
        },
        error: () => {
          this.errorMsg.set('Failed to publish office hour slot.');
          this.creatingSlot.set(false);
        },
      });
  }

  deleteSlot(slotId: string): void {
    this.http
      .delete(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/office-hours/${encodeURIComponent(slotId)}`,
      )
      .subscribe(() => {
        this.slots.update((list) => list.filter((s) => s.id !== slotId));
      });
  }

  startBooking(slotId: string): void {
    this.bookingSlotId.set(slotId);
    this.bookingAgenda = '';
    this.errorMsg.set('');
  }

  confirmBooking(slot: OfficeHourSlotDto): void {
    if (slot.slotPriceCents > 0) {
      this.checkoutSlot.set(slot);
      return;
    }

    this.bookingInProgress.set(true);
    this.errorMsg.set('');

    this.http
      .post<OfficeHourAppointmentDto>(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/office-hours/${encodeURIComponent(slot.id)}/book`,
        { agenda: this.bookingAgenda.trim() },
      )
      .subscribe({
        next: (appt) => {
          this.slots.update((list) =>
            list.map((s) => (s.id === slot.id ? { ...s, isBooked: true, appointment: appt } : s)),
          );
          this.bookingSlotId.set(null);
          this.bookingInProgress.set(false);
        },
        error: (err) => {
          this.errorMsg.set(
            err?.status === 409
              ? 'This slot was just booked by another learner.'
              : 'Could not complete booking.',
          );
          this.bookingInProgress.set(false);
          this.loadSlots();
        },
      });
  }

  onSlotCheckoutCompleted(): void {
    this.checkoutSlot.set(null);
    this.bookingSlotId.set(null);
    this.loadSlots();
  }

  cancelAppointment(appointmentId: string): void {
    this.http
      .delete(
        `/api/v1/courses/${encodeURIComponent(this.courseId)}/office-hours/appointments/${encodeURIComponent(appointmentId)}`,
      )
      .subscribe(() => {
        this.slots.update((list) =>
          list.map((s) =>
            s.appointment?.id === appointmentId ? { ...s, isBooked: false, appointment: null } : s,
          ),
        );
      });
  }
}
