import { test, expect } from '@playwright/test';
import type { APIRequestContext, Page } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';

// Credentials stay in memory; this suite only mutates the isolated verification stack.
const variables = Object.fromEntries(readFileSync(resolve('../.local/verify.env'), 'utf8').split(/\r?\n/)
  .filter(line => line.includes('=')).map(line => { const i = line.indexOf('='); return [line.slice(0, i), line.slice(i + 1)]; }));

async function fixture(request: APIRequestContext, baseURL: string | undefined) {
  if (!['http://localhost:18081', 'http://127.0.0.1:18081'].includes(baseURL || '')) throw new Error('Stock tests require the isolated verification stack on port 18081');
  const login = await request.post('/api/v1/auth/login', { data: {
    email: variables.DEMO_ADMIN_EMAIL, password: variables.DEMO_ADMIN_PASSWORD,
  } });
  expect(login.status()).toBe(200);
  const admin = { Authorization: 'Bearer ' + (await login.json()).accessToken };
  const suffix = randomUUID(), name = 'Stock keyboard ' + suffix.slice(0, 8);
  const created = await request.post('/api/v1/products', { headers: admin, data: { name, sku: 'STOCK-' + suffix, price: 25 } });
  expect(created.status()).toBe(201);
  const product = await created.json();
  const email = 'stock-' + suffix + '@example.test', password = randomUUID() + '-local';
  const registered = await request.post('/api/v1/auth/register', { data: { email, password } });
  expect(registered.status()).toBe(201);
  const buyer = { Authorization: 'Bearer ' + (await registered.json()).accessToken };
  return {
    product, email, password, buyer,
    async adjust(delta: number) {
      const response = await request.post(`/api/v1/admin/inventory/${product.id}/adjustments`, {
        headers: admin, data: { delta, reason: 'Isolated stock browser verification' },
      });
      expect(response.status()).toBe(200);
      return response.json();
    },
    async cart() {
      const response = await request.get('/api/v1/cart', { headers: buyer });
      expect(response.status()).toBe(200);
      return response.json();
    },
    async stock() {
      const response = await request.get(`/api/v1/admin/inventory/${product.id}`, { headers: admin });
      expect(response.status()).toBe(200);
      return response.json();
    },
    async set(quantity: number) {
      return request.put(`/api/v1/cart/items/${product.id}`, { headers: buyer, data: { quantity } });
    },
  };
}

async function login(page: Page, email: string, password: string) {
  await page.goto('/#/login');
  await page.getByLabel('Email', { exact: true }).fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Log in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Log out' })).toBeVisible();
}

test('stock lifecycle: visible sellout, limits, stale-page conflict, restock, last sale and exact retry', async ({ page, request, baseURL }) => {
  const f = await fixture(request, baseURL), errors: string[] = [];
  page.on('pageerror', error => errors.push(error.message));
  // Start at the actual storefront entry point, then filter to our isolated product.
  expect((await page.goto('/'))?.status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'The catalogue', exact: true })).toBeVisible();
  await page.getByLabel('Search', { exact: true }).fill(f.product.sku);
  await page.getByRole('button', { name: 'Apply filters' }).click();
  const card = page.locator('.product-card').filter({ hasText: f.product.name });
  await expect(card).toBeVisible();
  await expect(card.locator('.stock')).toHaveText('Out of stock');
  await card.click();
  await expect(page.getByRole('button', { name: 'Out of stock', exact: true })).toBeDisabled();
  await login(page, f.email, f.password);
  await page.goto('/#/products/' + f.product.id);
  const add = page.getByRole('button', { name: 'Set cart quantity', exact: true });
  const quantity = page.getByLabel('Quantity', { exact: true });
  await expect(page.locator('.stock')).toHaveText('Out of stock');
  await expect(quantity).toBeDisabled();
  await expect(add).toBeDisabled();
  const empty = await f.cart();
  const zero = await f.set(1);
  expect(zero.status()).toBe(409);
  expect((await zero.json()).message).toBe('Out of stock.');
  expect(await f.cart()).toEqual(empty);

  await f.adjust(1);
  await page.getByRole('button', { name: 'Refresh availability' }).click();
  await expect(page.locator('.stock')).toHaveText('In stock');
  await expect(add).toBeEnabled();
  await page.getByRole('link', { name: 'Catalogue', exact: true }).click();
  await page.getByLabel('Search', { exact: true }).fill(f.product.sku);
  await page.getByRole('button', { name: 'Apply filters' }).click();
  await expect(card.locator('.stock')).toHaveText('In stock');
  await card.click();
  await quantity.fill('2');
  await add.click();
  await expect(page.getByRole('alert')).toHaveText('Only 1 left.');
  await page.screenshot({ path: '../.local/stock-one-unit-limit.png', fullPage: true });
  const excess = await f.set(2);
  expect(excess.status()).toBe(409);
  expect((await excess.json()).message).toBe('Only 1 left.');
  expect(await f.cart()).toEqual(empty);
  // A still-open page thinks one is available, but the API sees the committed zero.
  await f.adjust(-1);
  await quantity.fill('1');
  const conflict = page.waitForResponse(r => r.url().endsWith('/cart/items/' + f.product.id) && r.request().method() === 'PUT');
  await add.click();
  expect((await conflict).status()).toBe(409);
  await expect(page.getByRole('alert')).toHaveText('Out of stock.');
  await expect(page.locator('.stock')).toHaveText('Out of stock');
  await expect(add).toBeDisabled();
  expect(await f.cart()).toEqual(empty);

  await f.adjust(1);
  await page.getByRole('button', { name: 'Refresh availability' }).click();
  await expect(add).toBeEnabled();
  await add.click();
  await expect(page.getByRole('status')).toContainText('Cart quantity updated');
  expect((await f.stock()).available).toBe(1);
  expect((await f.stock()).reserved).toBe(0);
  await page.getByRole('link', { name: 'Cart', exact: true }).click();
  const completed = page.waitForResponse(r => r.url().endsWith('/checkout') && r.request().method() === 'POST');
  await page.getByRole('button', { name: 'Place order', exact: true }).click();
  const response = await completed, order = await response.json();
  expect(response.status()).toBe(201);
  expect(order.status).toBe('CONFIRMED');
  const originalRequest = response.request();
  await expect(page.getByRole('heading', { name: 'confirmed', exact: true })).toBeVisible();
  expect((await f.stock()).available).toBe(0);
  expect((await f.cart()).items).toEqual([]);

  await page.getByRole('link', { name: 'Catalogue', exact: true }).click();
  await page.getByLabel('Search', { exact: true }).fill(f.product.sku);
  await page.getByRole('button', { name: 'Apply filters' }).click();
  await expect(card.locator('.stock')).toHaveText('Out of stock');
  await page.screenshot({ path: '../.local/stock-sold-out-catalogue.png', fullPage: true });
  await card.click();
  await expect(page.locator('.stock')).toHaveText('Out of stock');
  await expect(page.getByText('0 available.', { exact: false })).toBeVisible();
  await expect(add).toBeDisabled();
  expect((await f.set(1)).status()).toBe(409);
  const sold = await request.get('/api/v1/products/' + f.product.id);
  expect((await sold.json()).availableQuantity).toBe(0);
  await page.screenshot({ path: '../.local/stock-sold-out-detail.png', fullPage: true });

  async function retry() {
    await page.getByRole('link', { name: 'Cart', exact: true }).click();
    const retried = page.waitForResponse(r => r.url().endsWith('/checkout') && r.request().method() === 'POST');
    await page.getByRole('button', { name: 'Retry saved checkout' }).click();
    const replay = await retried;
    expect(replay.status()).toBe(201);
    expect(replay.request().headers()['idempotency-key']).toBe(originalRequest.headers()['idempotency-key']);
    expect(replay.request().postData()).toBe(originalRequest.postData());
    expect(await replay.json()).toEqual(order);
    await expect(page.getByRole('status').filter({ hasText: order.id })).toBeVisible();
  }
  await retry();
  await expect(page.getByText('Your cart is empty.', { exact: false })).toBeVisible();
  await page.screenshot({ path: '../.local/stock-checkout-retry.png', fullPage: true });
  await f.adjust(1);
  await page.goto('/#/products/' + f.product.id);
  await expect(page.locator('.stock')).toHaveText('In stock');
  await add.click();
  await expect(page.getByRole('status')).toContainText('Cart quantity updated');
  const restockedCart = await f.cart();
  await retry();
  expect(await f.cart()).toEqual(restockedCart);
  expect((await f.stock()).available).toBe(1);
  expect(errors).toEqual([]);
});

test('sold-out cart rejects stale increases without changes and still allows reductions and removal', async ({ page, request, baseURL }) => {
  const f = await fixture(request, baseURL);
  await f.adjust(3);
  expect((await f.set(3)).status()).toBe(200);
  await login(page, f.email, f.password);
  await page.getByRole('link', { name: 'Cart', exact: true }).click();
  const quantity = page.getByLabel('Quantity for ' + f.product.name, { exact: true });
  await expect(quantity).toHaveValue('3');
  // The stale cart still displays three available; submit a request within that old limit.
  await f.adjust(-3);
  // Another tab reduces the cart first, leaving this page's quantity and availability stale.
  expect((await f.set(1)).status()).toBe(200);
  const before = await f.cart();
  await quantity.fill('2');
  const rejected = page.waitForResponse(r => r.url().endsWith('/cart/items/' + f.product.id) && r.request().method() === 'PUT');
  await page.getByRole('button', { name: 'Update', exact: true }).click();
  expect((await rejected).status()).toBe(409);
  await expect(page.getByRole('alert')).toHaveText('Out of stock.');
  expect(await f.cart()).toEqual(before);
  await expect(page.locator('.stock')).toHaveText('Out of stock');
  await expect(page.getByRole('button', { name: 'Place order', exact: true })).toBeDisabled();
  // Refill while available, then drop stock again to exercise reductions above availability.
  await f.adjust(3);
  expect((await f.set(3)).status()).toBe(200);
  await f.adjust(-3);
  await page.goto('/#/catalogue');
  await page.getByRole('link', { name: 'Cart', exact: true }).click();
  await expect(quantity).toHaveValue('3');
  await expect(quantity).toBeEnabled();
  await quantity.fill('2');
  await page.getByRole('button', { name: 'Update', exact: true }).click();
  await expect(quantity).toHaveValue('2');
  await expect.poll(async () => (await f.cart()).items[0].quantity).toBe(2);
  await quantity.fill('1');
  await page.getByRole('button', { name: 'Update', exact: true }).click();
  await expect.poll(async () => (await f.cart()).items[0].quantity).toBe(1);
  await page.screenshot({ path: '../.local/stock-sold-out-cart.png', fullPage: true });
  await page.getByRole('button', { name: 'Remove', exact: true }).click();
  await expect(page.getByText('Your cart is empty.', { exact: false })).toBeVisible();
  expect((await f.cart()).items).toEqual([]);
  expect((await f.stock()).available).toBe(0);
  expect((await f.stock()).reserved).toBe(0);
});
