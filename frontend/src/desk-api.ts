import { Injectable, inject, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';

export interface Profile { username: string; roles: string[] }
export interface Payment { paymentId: string; customerId: string; amount: number; state: string; version: number; createdAt: string }
export interface Customer { id: string; name: string; dailyLimit: number; perPaymentLimit: number; reviewThreshold: number; usedToday: number }
export interface ExceptionRow extends Payment { reason: string }
export interface AuditEntry { action: string; actor: string; detail: string | null; createdAt: string }

@Injectable({ providedIn: 'root' })
export class DeskApi {
  private readonly http = inject(HttpClient);
  readonly profile = signal<Profile | null>(null);

  async session(): Promise<Profile | null> {
    try {
      const profile = await firstValueFrom(this.http.get<Profile>('/api/me'));
      this.profile.set(profile);
      return profile;
    } catch (e) {
      if (!(e instanceof HttpErrorResponse) || e.status !== 401) throw e;
      this.profile.set(null);
      return null;
    }
  }

  async login(username: string, password: string): Promise<void> {
    await firstValueFrom(this.http.post('/api/login', new HttpParams().set('username', username).set('password', password), {
      headers: { ...(await this.headers()), 'Content-Type': 'application/x-www-form-urlencoded' },
    }));
    await this.session();
  }

  async logout(): Promise<void> {
    await firstValueFrom(this.http.post('/api/logout', null, { headers: await this.headers() }));
    this.profile.set(null);
  }

  customers() { return firstValueFrom(this.http.get<Customer[]>('/api/customers')); }
  queue(state: string) { return firstValueFrom(this.http.get<ExceptionRow[]>('/api/exceptions', { params: { state } })); }
  audit(id: string) { return firstValueFrom(this.http.get<AuditEntry[]>(`/api/payments/${encodeURIComponent(id)}/audit`)); }

  async submit(key: string, customerId: string, amount: string) {
    return firstValueFrom(this.http.post<Payment>('/api/payments', { customerId, amount }, {
      headers: { ...(await this.headers()), 'Idempotency-Key': key },
    }));
  }

  async review(item: ExceptionRow, decision: 'APPROVE' | 'REJECT', note: string) {
    return firstValueFrom(this.http.post<Payment>(`/api/exceptions/${encodeURIComponent(item.paymentId)}/decision`,
        { version: item.version, decision, note }, { headers: await this.headers() }));
  }

  private async headers(): Promise<Record<string, string>> {
    const csrf = await firstValueFrom(this.http.get<{header: string; token: string}>('/api/csrf'));
    return { [csrf.header]: csrf.token };
  }
}

export function describeError(error: unknown): string {
  if (!(error instanceof HttpErrorResponse)) return 'The operation did not complete.';
  if (error.status === 401) return 'Sign in to continue.';
  if (error.status === 403) return 'Your current role cannot perform this operation.';
  return typeof error.error?.detail === 'string' ? error.error.detail : `The request failed (HTTP ${error.status}).`;
}
