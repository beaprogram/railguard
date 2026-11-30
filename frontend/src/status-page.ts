import { RouterLink } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { catchError, forkJoin, map, of, timeout } from 'rxjs';

interface Service {
  name: string;
  detail: string;
  path: string;
}

interface ServiceStatus extends Service {
  state: 'Checking' | 'Ready' | 'Unavailable';
}

const services: readonly Service[] = [
  { name: 'Gateway', detail: 'Routes API requests.', path: '/actuator/health/readiness' },
  { name: 'Payment intake', detail: 'Oracle connection for payment records.', path: '/api/system/payment-intake' },
  { name: 'Limits service', detail: 'Oracle connection for limit checks.', path: '/api/system/limits' },
  { name: 'Archive service', detail: 'Oracle connection for archive jobs.', path: '/api/system/archive' },
];

@Component({
  selector: 'railguard-status',
  imports: [RouterLink],
  template: `
    <header><span class="brand">RailGuard</span><a routerLink="/desk">Operations desk</a></header>
    <main>
      <div class="heading">
        <div>
          <h1>Service status</h1>
          <p>Check the gateway and services before starting the payment workflow.</p>
        </div>
        <button type="button" [disabled]="checking()" (click)="refresh()">Refresh status</button>
      </div>
      <dl aria-live="polite" [attr.aria-busy]="checking()">
        @for (service of status(); track service.path) {
          <div class="row">
            <dt><strong>{{ service.name }}</strong><span>{{ service.detail }}</span></dt>
            <dd [class.ready]="service.state === 'Ready'">{{ service.state }}</dd>
          </div>
        }
      </dl>
    </main>
  `,
})
export class StatusPage {
  private readonly http = inject(HttpClient);
  readonly checking = signal(false);
  readonly status = signal<ServiceStatus[]>(services.map(service => ({ ...service, state: 'Checking' })));

  constructor() {
    this.refresh();
  }

  refresh(): void {
    if (this.checking()) return;
    this.checking.set(true);
    forkJoin(services.map(service => this.http.get<{ status: string }>(service.path).pipe(
      timeout(6_000),
      map((response): ServiceStatus => ({ ...service, state: response.status === 'UP' ? 'Ready' : 'Unavailable' })),
      catchError(() => of<ServiceStatus>({ ...service, state: 'Unavailable' })),
    ))).subscribe(results => {
      this.status.set(results);
      this.checking.set(false);
    });
  }
}
