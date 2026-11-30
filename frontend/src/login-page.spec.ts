import { TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { describe, expect, it, vi } from 'vitest';
import { DeskApi } from './desk-api';
import { LoginPage } from './login-page';

describe('LoginPage', () => {
  async function setup(login: ReturnType<typeof vi.fn>) {
    await TestBed.configureTestingModule({
      imports: [LoginPage],
      providers: [provideRouter([]), { provide: DeskApi, useValue: { login } }],
    }).compileComponents();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const fixture = TestBed.createComponent(LoginPage);
    await fixture.whenStable();
    return { fixture, navigate };
  }

  it('uses the chosen identity and takes the user to the desk', async () => {
    const login = vi.fn().mockResolvedValue(undefined);
    const { fixture, navigate } = await setup(login);
    fixture.componentInstance.form.patchValue({ username: 'morgan' });
    await fixture.componentInstance.signIn();
    expect(login).toHaveBeenCalledWith('morgan', 'RailGuardDemo!21');
    expect(navigate).toHaveBeenCalledWith('/desk');
  });

  it('shows failed sign-in feedback and keeps the form usable', async () => {
    const login = vi.fn().mockRejectedValue(new Error('Sign-in failed'));
    const { fixture, navigate } = await setup(login);
    await fixture.componentInstance.signIn();
    await fixture.whenStable();
    expect(fixture.nativeElement.querySelector('[role="alert"]').textContent).toContain('The operation did not complete.');
    expect(fixture.nativeElement.querySelector('button').disabled).toBe(false);
    expect(navigate).not.toHaveBeenCalled();
  });
});
