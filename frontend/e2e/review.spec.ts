import { expect, test, type Page } from '@playwright/test';

async function signIn(page: Page, identity: string) {
  await page.goto('/');
  await page.getByLabel('Demo identity').selectOption(identity);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Payment operations' })).toBeVisible();
}

async function submit(page: Page, amount: string) {
  await page.getByLabel('Amount in CAD').fill(amount);
  const response = page.waitForResponse(r => r.url().endsWith('/api/payments') && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Submit payment' }).click();
  expect((await response).status()).toBe(200);
  const receipt = page.locator('p.notice', { has: page.locator('b') });
  await expect(receipt).toHaveText(/^(REVIEW|APPROVED|REJECTED) · [a-f0-9-]{36}$/);
  await expect(page.getByRole('button', { name: 'Submit payment' })).toBeEnabled();
  const [state, paymentId] = (await receipt.innerText()).split(' · ');
  return { state, paymentId };
}

test('an analyst submits an exception and a separate reviewer rejects it with an audit note', async ({ page, browser }) => {
  await signIn(page, 'alex');
  const payment = await submit(page, '250.00');
  expect(payment.state).toBe('REVIEW');
  const caseName = 'Open ' + payment.paymentId.slice(0, 8);
  await page.getByRole('button', { name: caseName, exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Audit history' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Reject', exact: true })).toHaveCount(0);

  const session = await browser.newContext();
  try {
    const reviewer = await session.newPage();
    await signIn(reviewer, 'morgan');
    await reviewer.getByRole('button', { name: caseName, exact: true }).click();
    await reviewer.getByLabel('Decision note').fill('Fixture confirmed by reviewer');
    await reviewer.getByRole('button', { name: 'Reject', exact: true }).click();
    await expect(reviewer.getByRole('status')).toHaveText('Decision recorded · REJECTED');
    await reviewer.getByLabel('Exception status').selectOption('REJECTED');
    await reviewer.getByRole('button', { name: caseName, exact: true }).click();
    await expect(reviewer.getByText('REVIEW_REJECTED', { exact: true })).toBeVisible();
    await expect(reviewer.getByText('Fixture confirmed by reviewer', { exact: true })).toBeVisible();
  } finally {
    await session.close();
  }
});

test('retrying a payment keeps its identity and a guarded route requires sign-in after logout', async ({ page }) => {
  await signIn(page, 'alex');
  await page.getByLabel('Customer').selectOption('DEMO-002');
  const first = await submit(page, '1.00');
  const retry = await submit(page, '1.00');
  expect(retry.paymentId).toBe(first.paymentId);
  expect(retry.state).toBe('APPROVED');
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'RailGuard' })).toBeVisible();
  await page.goto('/#/desk');
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
});
