import { CurrencyPipe, DatePipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { AuditEntry, Customer, DeskApi, describeError, ExceptionRow, Payment } from './desk-api';

@Component({
  selector: 'railguard-desk',
  imports: [CurrencyPipe, DatePipe, ReactiveFormsModule, RouterLink],
  templateUrl: './desk-page.html',
})
export class DeskPage {
  readonly api = inject(DeskApi);
  private readonly router = inject(Router);
  private readonly fb = inject(FormBuilder).nonNullable;
  readonly customerList = signal<Customer[]>([]);
  readonly queue = signal<ExceptionRow[]>([]);
  readonly selected = signal<ExceptionRow | null>(null);
  readonly activity = signal<AuditEntry[]>([]);
  readonly result = signal<Payment | null>(null);
  readonly filter = signal('OPEN');
  readonly status = signal('');
  readonly error = signal('');
  readonly busy = signal(false);
  readonly canReview = computed(() => this.api.profile()?.roles.some(role => role === 'REVIEWER' || role === 'ADMIN') ?? false);
  readonly intake = this.fb.group({
    customer: ['DEMO-001', Validators.required],
    amount: ['250.00', [Validators.required, Validators.pattern(/^\d{1,12}(\.\d{1,2})?$/)]],
    key: [crypto.randomUUID(), [Validators.required, Validators.pattern(/^[A-Za-z0-9._:-]{8,100}$/)]],
  });
  readonly decision = this.fb.group({ note: ['', [Validators.required, Validators.maxLength(500)]] });

  constructor() { void this.refresh(); }

  async refresh() {
    try {
      const [customers, queue] = await Promise.all([this.api.customers(), this.api.queue(this.filter())]);
      this.customerList.set(customers);
      this.queue.set(queue);
    } catch (error) {
      this.error.set(describeError(error));
    }
  }

  async setFilter(filter: string) {
    this.filter.set(filter);
    this.selected.set(null);
    this.activity.set([]);
    await this.refresh();
  }

  async open(row: ExceptionRow) {
    this.selected.set(row);
    this.activity.set([]);
    this.decision.reset();
    try {
      const history = await this.api.audit(row.paymentId);
      if (this.selected()?.paymentId === row.paymentId) this.activity.set(history);
    } catch (error) { this.error.set(describeError(error)); }
  }

  newKey() { this.intake.controls.key.setValue(crypto.randomUUID()); }

  async submit() {
    if (this.intake.invalid) return;
    await this.perform(async () => {
      const { key, customer, amount } = this.intake.getRawValue();
      const result = await this.api.submit(key, customer, amount);
      this.result.set(result);
      this.status.set(`Payment recorded · ${result.state}`);
      await this.refresh();
    });
  }

  async review(decision: 'APPROVE' | 'REJECT') {
    const row = this.selected();
    const note = this.decision.getRawValue().note.trim();
    if (!row || !note || this.decision.invalid) return;
    await this.perform(async () => {
      const result = await this.api.review(row, decision, note);
      this.status.set(`Decision recorded · ${result.state}`);
      this.selected.set(null);
      await this.refresh();
    });
  }

  async signOut() {
    await this.perform(async () => {
      await this.api.logout();
      await this.router.navigateByUrl('/login');
    });
  }

  private async perform(operation: () => Promise<void>) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.status.set('');
    try { await operation(); }
    catch (error) { this.error.set(describeError(error)); }
    finally { this.busy.set(false); }
  }
}
