import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';

test('preview browser registration and login succeed; same-tab refresh requires login again', async ({ page, baseURL }) => {
  const email = 'preview-auth-' + randomUUID() + '@example.test', password = randomUUID() + '-local';
  await page.goto('/#/register');
  await page.getByLabel('Email', { exact: true }).fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  const registration = page.waitForResponse(r => r.url().endsWith('/auth/register') && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Create account', exact: true }).click();
  const registered = await registration;
  expect(registered.status()).toBe(201);
  expect(await registered.request().headerValue('origin')).toBe(baseURL);
  await expect(page.getByRole('button', { name: 'Log out' })).toBeVisible();
  await page.getByRole('button', { name: 'Log out' }).click();
  async function login() {
    await page.goto('/#/login');
    await page.getByLabel('Email', { exact: true }).fill(email);
    await page.getByLabel('Password', { exact: true }).fill(password);
    const response = page.waitForResponse(r => r.url().endsWith('/auth/login') && r.request().method() === 'POST');
    await page.getByRole('button', { name: 'Log in', exact: true }).click();
    expect((await response).status()).toBe(200);
    await expect(page.getByRole('button', { name: 'Log out' })).toBeVisible();
  }
  await login();
  await page.getByRole('link', { name: 'Cart', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Shopping cart' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Log in to continue' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Log out' })).toHaveCount(0);
  await login();
});

test('preview rejects actual POST from an untrusted origin and preserves authentication and role checks', async ({ request, baseURL }) => {
  const account = { email: 'origin-guard-' + randomUUID() + '@example.test', password: randomUUID() + '-local' };
  const rejected = await request.post('/api/v1/auth/register', { headers: { Origin: 'http://untrusted.example' }, data: account });
  expect(rejected.status()).toBe(403);
  expect(await rejected.text()).toBe('Invalid CORS request');
  expect(rejected.headers()['access-control-allow-origin']).toBeUndefined();
  expect((await request.get('/api/v1/cart', { headers: { Origin: baseURL! } })).status()).toBe(401);
  const registered = await request.post('/api/v1/auth/register', { headers: { Origin: baseURL! }, data: account });
  expect(registered.status()).toBe(201);
  const session = await registered.json();
  const forbidden = await request.get('/api/v1/admin/products', { headers: { Origin: baseURL!, Authorization: 'Bearer ' + session.accessToken } });
  expect(forbidden.status()).toBe(403);
  expect((await forbidden.json()).message).toBe('Access denied');
});
