import { Component, inject } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideHttpClient } from '@angular/common/http';
import { CanActivateFn, Router, RouterOutlet, provideRouter, withHashLocation } from '@angular/router';
import { DeskApi } from './desk-api';
import { DeskPage } from './desk-page';
import { LoginPage } from './login-page';
import { StatusPage } from './status-page';

@Component({ selector: 'railguard-root', imports: [RouterOutlet], template: '<router-outlet />' })
class App {}

const requiresSession: CanActivateFn = async () => {
  const api = inject(DeskApi);
  const router = inject(Router);
  try { if (await api.session()) return true; }
  catch { /* A failed session check must not open the protected desk. */ }
  return router.parseUrl('/login');
};

bootstrapApplication(App, { providers: [
  provideHttpClient(),
  provideRouter([
    { path: '', pathMatch: 'full', redirectTo: 'desk' },
    { path: 'desk', component: DeskPage, canActivate: [requiresSession] },
    { path: 'login', component: LoginPage },
    { path: 'status', component: StatusPage },
    { path: '**', redirectTo: 'desk' },
  ], withHashLocation()),
] }).catch((error: unknown) => console.error('Unable to start RailGuard', error));
