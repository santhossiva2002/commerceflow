const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const assert = require('node:assert/strict');
const root = path.resolve(__dirname, '..');
const envFile = path.join(root, '.local', 'verify.env');
const env = Object.fromEntries(fs.readFileSync(envFile, 'utf8').split(/\r?\n/).filter(l=>l.includes('=')).map(l=>{
  const i=l.indexOf('='); return [l.slice(0,i),l.slice(i+1)];
}));
const base = 'http://localhost:18080';
const stateFile = path.join(root, '.local', 'runtime-state.json');
async function request(route, method='GET', body, token='', extra={}) {
  const response = await fetch(base+'/api/v1'+route, {
    method, headers:{...(body?{'Content-Type':'application/json'}:{}),...(token?{Authorization:'Bearer '+token}:{}),...extra},
    ...(body?{body:JSON.stringify(body)}:{}), signal:AbortSignal.timeout(15000)
  });
  if(!response.ok) throw new Error(method+' '+route+' returned '+response.status);
  return response.status===204 ? null : response.json();
}
async function until(condition, label, milliseconds=60000) {
  const deadline=Date.now()+milliseconds;
  while(Date.now()<deadline) {
    try { if(await condition()) return; } catch { /* wait for the specified readiness condition */ }
    await new Promise(resolve=>setTimeout(resolve,500));
  }
  throw new Error('Timed out waiting for '+label);
}
async function ready() {
  await until(async()=> (await fetch(base+'/actuator/health/readiness',{signal:AbortSignal.timeout(2000)})).ok, 'API readiness',90000);
}
async function admin() { return request('/auth/login','POST',{email:env.DEMO_ADMIN_EMAIL,password:env.DEMO_ADMIN_PASSWORD}); }
async function main() {
  await ready();
  const operator=await admin();
  if(process.argv[2]==='prepare') {
    const email='restart-'+randomUUID()+'@example.test', password=randomUUID()+'-local-only';
    const customer=await request('/auth/register','POST',{email,password});
    const product=await request('/products','POST',{name:'Restart verification product',sku:'RESTART-'+randomUUID(),price:42.50},operator.accessToken);
    await request('/admin/inventory/'+product.id+'/adjustments','POST',{delta:5,reason:'Isolated restart verification'},operator.accessToken);
    const cart=await request('/cart/items/'+product.id,'PUT',{quantity:2},customer.accessToken);
    const key=randomUUID(), body={cartVersion:cart.version,paymentOutcome:'SUCCESS'};
    const order=await request('/checkout','POST',body,customer.accessToken,{'Idempotency-Key':key});
    assert.equal(order.status,'CONFIRMED');
    const remainingCart=await request('/cart/items/'+product.id,'PUT',{quantity:1},customer.accessToken);
    fs.writeFileSync(stateFile,JSON.stringify({email,password,productId:product.id,order,key,body,cartVersion:remainingCart.version}));
    console.log('PREPARED: isolated order committed while Kafka was offline; cart left populated for restart verification.');
    return;
  }
  const state=JSON.parse(fs.readFileSync(stateFile,'utf8'));
  const customer=await request('/auth/login','POST',{email:state.email,password:state.password});
  const replay=await request('/checkout','POST',state.body,customer.accessToken,{'Idempotency-Key':state.key});
  assert.deepEqual(replay,state.order);
  const cart=await request('/cart','GET',undefined,customer.accessToken);
  assert.equal(cart.version,state.cartVersion); assert.equal(cart.items.length,1); assert.equal(cart.items[0].quantity,1);
  const stock=await request('/admin/inventory/'+state.productId,'GET',undefined,operator.accessToken);
  assert.equal(stock.onHand,3);assert.equal(stock.reserved,0);
  const history=await request('/orders','GET',undefined,customer.accessToken);
  assert.equal(history.totalElements,1);
  if(process.argv.includes('--retry-parked')) {
    const pending=await request('/admin/outbox','GET',undefined,operator.accessToken);
    for(const event of pending.filter(e=>e.aggregateId===state.order.id&&e.dead)) {
      await request('/admin/outbox/'+event.eventId+'/retry','POST',undefined,operator.accessToken);
      console.log('RECOVERY: explicitly retried the event parked after five failed publications.');
    }
  }
  await until(async()=>{
    const notifications=await request('/notifications','GET',undefined,customer.accessToken);
    return notifications.filter(n=>n.orderId===state.order.id).length===1;
  },'durable notification recovery');
  await request('/products/'+state.productId);
  await request('/products/'+state.productId);
  const cache=await request('/admin/cache/stats','GET',undefined,operator.accessToken);
  assert.ok(cache.hit>=1);
  console.log('VERIFIED: order, cart, stock and original checkout response survived API/PostgreSQL restart; Kafka recovery stored one notification.');
  console.log('CACHE COUNTS: '+JSON.stringify(cache));
}
main().catch(error=>{console.error('Runtime verification failed: '+error.message);process.exitCode=1;});
