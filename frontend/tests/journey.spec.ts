import { test, expect } from '@playwright/test';
import type { Page } from '@playwright/test';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { randomUUID } from 'node:crypto';
// Only the generated, ignored verification configuration is consumed. Never print credentials/tokens.
const variables = Object.fromEntries(readFileSync(resolve('../.local/verify.env'),'utf8').split(/\r?\n/)
  .filter(line=>line.includes('=')).map(line=>{const i=line.indexOf('=');return [line.slice(0,i),line.slice(i+1)];}));
const adminEmail=variables.DEMO_ADMIN_EMAIL, adminPassword=variables.DEMO_ADMIN_PASSWORD;
async function login(page:Page,email:string,password:string) {
  await page.goto('/#/login');
  await page.getByLabel('Email',{exact:true}).fill(email);
  await page.getByLabel('Password',{exact:true}).fill(password);
  await page.getByRole('button',{name:'Log in',exact:true}).click();
  await expect(page.getByRole('button',{name:'Log out'})).toBeVisible();
}
test('complete customer/admin journey, failed payment, lost-response retry and ownership', async ({browser,page})=>{
  const suffix=randomUUID().slice(0,8), name='Desk Lamp '+suffix, sku='LAMP-'+suffix, category='Lighting '+suffix;
  const customerEmail='shopper-'+suffix+'@example.test', password=randomUUID()+'-local';
  const browserErrors:string[]=[];
  page.on('pageerror',e=>browserErrors.push(e.message));
  await login(page,adminEmail,adminPassword);
  await page.getByRole('link',{name:'Admin catalogue',exact:true}).click();
  await page.getByLabel('Category name',{exact:true}).fill(category);
  await page.getByLabel('Category slug',{exact:true}).fill('lighting-'+suffix);
  await page.getByRole('button',{name:'Save category',exact:true}).click();
  await expect(page.getByRole('status')).toContainText('Category saved');
  await page.getByLabel('Product name',{exact:true}).fill(name);
  await page.getByLabel('SKU',{exact:true}).fill(sku);
  await page.getByLabel('Price (INR)',{exact:true}).fill('1499.00');
  await page.getByRole('combobox',{name:'Product category',exact:true}).selectOption({label:category});
  await page.getByRole('button',{name:'Save product',exact:true}).click();
  await expect(page.getByRole('status')).toContainText('Product saved');
  const row=page.getByRole('row').filter({hasText:name});
  await expect(page.getByRole('table')).toBeVisible();
  for(let pageNumber=0;pageNumber<100 && !(await row.isVisible());pageNumber++) {
    const loaded=page.waitForResponse(r=>r.url().includes('/api/v1/admin/products?'));
    await page.getByRole('button',{name:'Next',exact:true}).click();
    await loaded;
    await expect(page.getByRole('table')).toBeVisible();
  }
  await row.getByRole('button',{name:'Stock',exact:true}).click();
  await page.getByLabel('Stock change',{exact:true}).fill('10');
  await page.getByLabel('Audit reason',{exact:true}).fill('Browser journey initial stock');
  await page.getByRole('button',{name:'Adjust stock',exact:true}).click();
  await expect(page.getByText('Stock adjusted and audit recorded.')).toBeVisible();
  // Update and preserve the category.
  await row.getByRole('button',{name:'Edit',exact:true}).click();
  await page.getByLabel('Price (INR)',{exact:true}).fill('1599.00');
  await page.getByRole('button',{name:'Save product',exact:true}).click();
  await expect(row).toContainText('1,599');
  await page.getByRole('button',{name:'Log out'}).click();
  await page.goto('/#/register');
  await page.getByLabel('Email',{exact:true}).fill(customerEmail);
  await page.getByLabel('Password',{exact:true}).fill(password);
  await page.getByRole('button',{name:'Create account',exact:true}).click();
  await expect(page.getByRole('button',{name:'Log out'})).toBeVisible();
  await expect(page.getByRole('link',{name:'Admin catalogue',exact:true})).toHaveCount(0);
  await page.getByLabel('Search',{exact:true}).fill(suffix);
  await page.getByRole('combobox',{name:'Category',exact:true}).selectOption({label:category});
  await page.getByLabel('Min price',{exact:true}).fill('1500');
  await page.getByLabel('Max price',{exact:true}).fill('1600');
  await page.getByRole('button',{name:'Apply filters'}).click();
  await expect(page.getByRole('heading',{name,exact:true})).toBeVisible();
  await page.getByRole('link').filter({has:page.getByRole('heading',{name,exact:true})}).click();
  await page.getByLabel('Quantity',{exact:true}).fill('2');
  await page.getByRole('button',{name:'Set cart quantity'}).click();
  await expect(page.getByRole('status')).toContainText('Cart quantity updated');
  await page.getByRole('link',{name:'Cart',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Shopping cart'})).toBeVisible();
  await page.getByRole('combobox',{name:'Simulated payment',exact:true}).selectOption('FAILURE');
  await page.getByRole('button',{name:'Place order',exact:true}).click();
  await expect(page.getByRole('heading',{name:'payment failed',exact:true})).toBeVisible();
  await page.getByRole('button',{name:'Start a new checkout'}).click();
  await page.getByRole('combobox',{name:'Simulated payment',exact:true}).selectOption('SUCCESS');
  let savedKey='', savedBody='', orderId='';
  // Let the real API commit, then lose the response before it reaches React.
  await page.route('**/api/v1/checkout',async route=>{
    savedKey=route.request().headers()['idempotency-key'];
    savedBody=route.request().postData()||'';
    const response=await route.fetch();
    const data=await response.json();orderId=data.id;
    await route.abort('failed');
  },{times:1});
  await page.getByRole('button',{name:'Place order',exact:true}).click();
  await expect(page.getByRole('alert')).toContainText('Could not reach the server');
  // Refresh clears the in-memory access token, but not the saved checkout intent.
  await page.reload();
  await expect(page.getByRole('heading',{name:'Log in to continue'})).toBeVisible();
  await login(page,customerEmail,password);
  await page.getByRole('link',{name:'Cart',exact:true}).click();
  const retry=page.waitForRequest(r=>r.url().endsWith('/api/v1/checkout')&&r.method()==='POST');
  await page.getByRole('button',{name:'Retry saved checkout'}).click();
  const request=await retry;
  expect(request.headers()['idempotency-key']).toBe(savedKey);
  expect(request.postData()).toBe(savedBody);
  await expect(page.getByRole('heading',{name:'confirmed',exact:true})).toBeVisible();
  await expect(page.getByRole('status').filter({hasText:orderId})).toBeVisible();
  await page.getByRole('link',{name:'Orders',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Order '+orderId.slice(0,8),exact:true})).toBeVisible();
  await page.getByRole('heading',{name:'Order '+orderId.slice(0,8),exact:true}).getByRole('link').click();
  await expect(page.getByRole('heading',{name:'What you ordered'})).toBeVisible();
  await expect(page.getByText(name,{exact:true})).toBeVisible();
  await page.getByRole('link',{name:'Notifications',exact:true}).click();
  await expect(async()=>{
    await page.getByRole('button',{name:'Refresh notifications'}).click();
    await expect(page.getByRole('heading',{name:'Your order is confirmed.'}).first()).toBeVisible();
  }).toPass({timeout:20000,intervals:[300,600,1000]});
  const adminContext=await browser.newContext(), adminPage=await adminContext.newPage();
  await login(adminPage,adminEmail,adminPassword);
  await adminPage.goto('/#/admin/orders');
  const orderRow=adminPage.locator('article').filter({has:adminPage.getByRole('heading',{name:'Order '+orderId.slice(0,8),exact:true})});
  await orderRow.getByRole('button',{name:'Move to processing'}).click();
  await expect(orderRow.getByRole('button',{name:'Move to shipped'})).toBeVisible();
  await orderRow.getByRole('button',{name:'Move to shipped'}).click();
  await expect(orderRow.getByRole('button',{name:'Move to delivered'})).toBeVisible();
  await orderRow.getByRole('button',{name:'Move to delivered'}).click();
  await expect(orderRow.locator('.badge')).toHaveText('delivered');
  await page.goto('/#/orders/'+orderId);
  await expect(page.getByRole('heading',{name:'delivered',exact:true})).toBeVisible();
  await expect(page.getByRole('button',{name:'Cancel order'})).toHaveCount(0);
  // Save only nonsecret identifiers for the process-restart check.
  writeFileSync(resolve('../.local/restart-evidence.json'),JSON.stringify({orderId,customerEmail,productName:name}));
  expect(browserErrors).toEqual([]);
  await page.screenshot({path:'../.local/order-desktop.png',fullPage:true});
  await page.setViewportSize({width:390,height:844});
  await page.goto('/#/catalogue');
  await expect(page.getByRole('heading',{name:'Everyday essentials.'})).toBeVisible();
  await page.screenshot({path:'../.local/catalogue-mobile.png',fullPage:true});
  await adminContext.close();
});

test('catalogue pagination, customer cancellation and administrator deactivation', async ({page,request})=>{
  const suffix=randomUUID().slice(0,8);
  const loginResponse=await request.post('/api/v1/auth/login',{data:{email:adminEmail,password:adminPassword}});
  expect(loginResponse.ok()).toBeTruthy();
  const session=await loginResponse.json(), headers={Authorization:'Bearer '+session.accessToken};
  const categoryResponse=await request.post('/api/v1/categories',{headers,data:{name:'Pagination '+suffix,slug:'pages-'+suffix}});
  expect(categoryResponse.status()).toBe(201);
  const category=await categoryResponse.json();
  let selected:{id:number;name:string}|undefined;
  for(let i=0;i<13;i++) {
    const response=await request.post('/api/v1/products',{headers,data:{name:'Page item '+suffix+' '+i,sku:'PAGE-'+suffix+'-'+i,price:10+i,categoryId:category.id}});
    expect(response.status()).toBe(201);
    const product=await response.json();if(i===12)selected=product;
  }
  await request.post('/api/v1/admin/inventory/'+selected!.id+'/adjustments',{headers,data:{delta:3,reason:'Browser pagination/cancellation test'}});
  await page.goto('/#/catalogue');
  await page.getByRole('combobox',{name:'Category',exact:true}).selectOption({label:category.name});
  await page.getByRole('button',{name:'Apply filters'}).click();
  await expect(page.locator('.product-card')).toHaveCount(12);
  await page.getByRole('button',{name:'Next',exact:true}).click();
  await expect(page.locator('.product-card')).toHaveCount(1);
  await expect(page.getByRole('heading',{name:selected!.name,exact:true})).toBeVisible();
  const email='cancel-'+suffix+'@example.test',password=randomUUID()+'-local';
  expect((await request.post('/api/v1/auth/register',{data:{email,password}})).status()).toBe(201);
  await login(page,email,password);
  await page.goto('/#/products/'+selected!.id);
  await page.getByRole('button',{name:'Set cart quantity'}).click();
  await expect(page.getByRole('status')).toContainText('Cart quantity updated');
  await page.getByRole('link',{name:'Cart',exact:true}).click();
  await page.getByRole('button',{name:'Place order',exact:true}).click();
  await expect(page.getByRole('heading',{name:'confirmed',exact:true})).toBeVisible();
  await page.getByRole('status').getByRole('link').click();
  await page.getByRole('button',{name:'Cancel order',exact:true}).click();
  await expect(page.getByRole('heading',{name:'cancelled',exact:true})).toBeVisible();
  await expect(page.getByText('refunded',{exact:true})).toBeVisible();
  await page.getByRole('button',{name:'Log out'}).click();
  await login(page,adminEmail,adminPassword);
  await page.goto('/#/admin');
  const row=page.getByRole('row').filter({hasText:selected!.name});
  await expect(page.getByRole('table')).toBeVisible();
  for(let pageNumber=0;pageNumber<100 && !(await row.isVisible());pageNumber++) {
    const loaded=page.waitForResponse(r=>r.url().includes('/api/v1/admin/products?'));
    await page.getByRole('button',{name:'Next',exact:true}).click();
    await loaded;
    await expect(page.getByRole('table')).toBeVisible();
  }
  await row.getByRole('button',{name:'Deactivate',exact:true}).click();
  await expect(row).toContainText('Inactive');
  await page.goto('/#/products/'+selected!.id);
  await expect(page.getByRole('alert')).toContainText('Product not found');
});
