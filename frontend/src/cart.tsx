import { useState } from 'react';
import type { FormEvent } from 'react';
import { ApiFailure, api } from './api';
import { useAuth } from './auth';
import type { Cart, CheckoutIntent, Order, PaymentOutcome } from './types';
import { Empty, ErrorMessage, Loading, StockBadge, human, money, stockMessage, useLoad } from './ui';

function readIntent(key:string): CheckoutIntent | null {
  try {
    const value = JSON.parse(sessionStorage.getItem(key) || 'null');
    return value && typeof value.key === 'string' && Number.isInteger(value.body?.cartVersion)
      && ['SUCCESS','FAILURE'].includes(value.body?.paymentOutcome) ? value : null;
  } catch { return null; }
}
export function CartPage() {
  const { session } = useAuth();
  const storageKey = 'commerceflow.checkout.' + session!.id;
  const cart = useLoad<Cart>('/cart');
  const [pending,setPending] = useState<CheckoutIntent|null>(()=>readIntent(storageKey));
  const [result,setResult] = useState<Order>(), [error,setError] = useState<unknown>(), [busy,setBusy] = useState(false);
  const [outcome,setOutcome] = useState<PaymentOutcome>('SUCCESS');
  async function quantity(e:FormEvent<HTMLFormElement>, productId:number) {
    e.preventDefault(); setError(undefined);
    const quantity = Number(new FormData(e.currentTarget).get('quantity'));
    const item = cart.data?.items.find(i=>i.productId === productId);
    if (item && quantity > item.quantity && quantity > item.availableQuantity) {
      setError(new Error(stockMessage(item.availableQuantity))); return;
    }
    setBusy(true);
    try { cart.setData(await api<Cart>('/cart/items/'+productId, 'PUT', {quantity})); }
    catch(e) { setError(e); if (e instanceof ApiFailure && e.status === 409) cart.reload(); }
    finally { setBusy(false); }
  }
  async function remove(id:number) {
    setBusy(true); setError(undefined);
    try { cart.setData(await api<Cart>('/cart/items/'+id,'DELETE')); }
    catch(e) { setError(e); } finally { setBusy(false); }
  }
  async function checkout() {
    if (!cart.data && !pending) return;
    setBusy(true); setError(undefined);
    try {
      const intent:CheckoutIntent = pending || { key:crypto.randomUUID(), body:{cartVersion:cart.data!.version,paymentOutcome:outcome} };
      // Persist BEFORE sending; never create a fresh key automatically after a failure.
      sessionStorage.setItem(storageKey, JSON.stringify(intent));
      setPending(intent);
      const order = await api<Order>('/checkout','POST',intent.body,{'Idempotency-Key':intent.key});
      setResult(order); cart.reload();
    } catch(e) { setError(e); } finally { setBusy(false); }
  }
  function newCheckout() {
    sessionStorage.removeItem(storageKey); setPending(null); setResult(undefined); setError(undefined); cart.reload();
  }
  return <><div className="page-title"><span className="eyebrow">YOUR SELECTION</span><h1>Shopping cart</h1><p>Final prices and stock are checked when you place your order.</p></div>
    <ErrorMessage error={error || cart.error}/>
    {result && <section className={'notice ' + (result.status === 'PAYMENT_FAILED' ? 'error':'')} role="status"><h2>{human(result.status)}</h2>
      <p>Order <a href={'#/orders/'+result.id}>{result.id}</a> · {money(result.total)}</p>
      <p>{result.status==='PAYMENT_FAILED'?'The simulated payment failed. Your items remain in the cart and stock was released.':'Your order is saved. A confirmation will appear in notifications.'}</p>
    </section>}
    {pending && <div className="notice"><strong>A checkout attempt is saved.</strong><p>Retry sends the original request. If its result is unknown, check order history before starting another checkout.</p>
      <div className="actions"><button disabled={busy} onClick={checkout}>Retry saved checkout</button><button disabled={busy} className="secondary" onClick={newCheckout}>Start a new checkout</button><a href="#/orders">View order history</a></div></div>}
    {cart.loading ? <Loading/> : cart.data && <div className="cart-layout"><section className="panel">
      {cart.data.items.length ? cart.data.items.map(item => <article className="cart-item" key={item.productId+':'+item.quantity}>
        <div><a href={'#/products/'+item.productId}><h3>{item.name}</h3></a><small>{item.sku}</small><p>{money(item.price)} each{!item.active && <strong className="danger"> · Unavailable; remove to checkout</strong>}</p><StockBadge available={item.availableQuantity}/>{item.quantity > item.availableQuantity && <p className="danger">{stockMessage(item.availableQuantity)} Reduce the quantity or remove this item before checkout.</p>}</div>
        <form className="quantity-form" onSubmit={e=>quantity(e,item.productId)}><label>Quantity<input aria-label={'Quantity for '+item.name} name="quantity" type="number" min="1" max="99" defaultValue={item.quantity} required disabled={busy || !!pending}/></label>
          <button className="secondary" disabled={busy || !!pending}>Update</button></form><strong>{money(item.price*item.quantity)}</strong>
        <button className="text-button" disabled={busy || !!pending} onClick={()=>remove(item.productId)}>Remove</button>
      </article>) : <Empty>Your cart is empty. <a href="#/catalogue">Explore the catalogue.</a></Empty>}
    </section><aside className="panel checkout-panel"><h2>Order preview</h2><div className="section-line"><span>Total</span><strong className="price">{money(cart.data.total)}</strong></div><p className="muted">INR · No delivery charges in this local demo.</p>
      <label>Simulated payment<select value={outcome} onChange={e=>setOutcome(e.target.value as PaymentOutcome)} disabled={busy || !!pending}><option value="SUCCESS">Successful payment</option><option value="FAILURE">Failed payment</option></select></label>
      <p className="muted">This is a simulation. No card or real payment is needed.</p><button disabled={busy || !!pending || !cart.data.items.length || cart.data.items.some(i=>!i.active || i.quantity > i.availableQuantity)} onClick={checkout}>{busy?'Placing order…':'Place order'}</button>
    </aside></div>}
  </>;
}
