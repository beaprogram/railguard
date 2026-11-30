import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { DeskApi, describeError } from './desk-api';

@Component({
  selector: 'railguard-login',
  imports: [ReactiveFormsModule, RouterLink],
  template: `
    <main class="login">
      <h1>RailGuard</h1>
      <p>Sign in to the fictional payment operations desk.</p>
      <form class="panel" [formGroup]="form" (ngSubmit)="signIn()">
        <label for="identity">Demo identity</label>
        <select id="identity" formControlName="username">
          <option value="alex">Alex · Analyst</option>
          <option value="morgan">Morgan · Reviewer</option>
          <option value="casey">Casey · Administrator</option>
        </select>
        <label for="password">Demo password</label>
        <input id="password" formControlName="password" type="password" autocomplete="current-password">
        <p class="hint">All local identities use <code>RailGuardDemo!21</code>.</p>
        <button type="submit" [disabled]="form.invalid || busy()">Sign in</button>
        @if (error()) { <p role="alert" class="error">{{ error() }}</p> }
      </form>
      <p><a routerLink="/status">View service status</a></p>
    </main>
  `,
})
export class LoginPage {
  private readonly api = inject(DeskApi);
  private readonly router = inject(Router);
  readonly form = inject(FormBuilder).nonNullable.group({
    username: ['alex', Validators.required], password: ['RailGuardDemo!21', Validators.required],
  });
  readonly busy = signal(false);
  readonly error = signal('');

  async signIn() {
    this.error.set('');
    this.busy.set(true);
    try {
      const { username, password } = this.form.getRawValue();
      await this.api.login(username, password);
      await this.router.navigateByUrl('/desk');
    } catch (error) {
      this.error.set(describeError(error));
    } finally {
      this.busy.set(false);
    }
  }
}
