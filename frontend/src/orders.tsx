import { useState } from 'react';
import { api } from './api';
import type { Order, OrderSummary, Page, Notification } from './types';
import { Empty, ErrorMessage, Loading, Pager, human, money, useLoad } from './ui';

export function OrdersPage({ admin=false }: { admin?:boolean }) {
  const [page,setPage] = useState(0), [busy,setBusy] = useState(false), [error,setError] = useState<unknown>();
  const orders = useLoad<Page<OrderSummary>>((admin?'/admin':'')+'/orders?page='+page+'&size=10');
  const next:Record<string,string> = {CONFIRMED:'PROCESSING',PROCESSING:'SHIPPED',SHIPPED:'DELIVERED'};
  async function fulfil(order:OrderSummary) {
    setBusy(true); setError(undefined);
    try { await api('/admin/orders/'+order.id+'/status','PUT',{status:next[order.status]}); orders.reload(); }
    catch(e) { setError(e); } finally { setBusy(false); }
  }
  return <><div className="page-title"><span className="eyebrow">{admin?'OPERATIONS':'YOUR ACCOUNT'}</span><h1>{admin?'Order fulfilment':'Order history'}</h1><p>Every order, with its original items and prices.</p></div>
    <ErrorMessage error={error||orders.error}/>{orders.loading?<Loading/>:orders.data?.content.length?<div className="stack">{orders.data.content.map(order=><article className="panel order-row" key={order.id}>
      <div><span className={'badge '+order.status.toLowerCase()}>{human(order.status)}</span><h3><a href={(admin?'#/admin/orders/':'#/orders/')+order.id}>Order {order.id.slice(0,8)}</a></h3>
        <small>{new Date(order.createdAt).toLocaleString()}</small></div><strong>{money(order.total)}</strong><a href={(admin?'#/admin/orders/':'#/orders/')+order.id}>View details →</a>
      {admin&&next[order.status]&&<button disabled={busy} onClick={()=>fulfil(order)}>Move to {human(next[order.status])}</button>}
    </article>)}</div>:!orders.error&&<Empty>No orders yet.</Empty>}
    {orders.data&&<Pager page={page} totalPages={orders.data.totalPages} onChange={setPage}/>}
  </>;
}
export function OrderDetail({ id,admin=false }: { id:string;admin?:boolean }) {
  const order = useLoad<Order>((admin?'/admin':'')+'/orders/'+id);
  const [busy,setBusy]=useState(false),[error,setError]=useState<unknown>();
  async function cancel() {
    setBusy(true);setError(undefined);
    try { order.setData(await api<Order>('/orders/'+id+'/cancel','POST')); }
    catch(e){setError(e);}finally{setBusy(false);}
  }
  return <><a className="back" href={admin?'#/admin/orders':'#/orders'}>← Order history</a><ErrorMessage error={error||order.error}/>{order.loading?<Loading/>:order.data&&<>
    <div className="page-title"><span className="eyebrow">ORDER {id.slice(0,8)}</span><h1>{human(order.data.status)}</h1><p>{id}</p></div>
    <div className="detail-grid"><section className="panel"><h2>What you ordered</h2>{order.data.items.map(item=><div className="summary-item" key={item.productId}><div><h3>{item.name}</h3><small>{item.sku} · {item.quantity} × {money(item.unitPrice)}</small></div><strong>{money(item.unitPrice*item.quantity)}</strong></div>)}
      <div className="section-line total"><span>Total</span><strong>{money(order.data.total)}</strong></div><p>Payment: <strong>{human(order.data.paymentStatus)}</strong></p>
      {!admin&&order.data.status==='CONFIRMED'&&<><p className="muted">Cancel before processing begins to return stock and simulate a refund.</p><button className="secondary" disabled={busy} onClick={cancel}>{busy?'Cancelling…':'Cancel order'}</button></>}
    </section><aside className="panel"><h2>Order timeline</h2><ol className="timeline">{order.data.history.map((h,i)=><li key={i}><strong>{human(h.status)}</strong><p>{h.reason}</p><small>{new Date(h.createdAt).toLocaleString()}</small></li>)}</ol></aside></div>
  </>}</>;
}
export function NotificationsPage() {
  const notifications=useLoad<Notification[]>('/notifications');
  return <><div className="page-title"><span className="eyebrow">YOUR ACCOUNT</span><h1>Notifications</h1><p>Simulated messages, delivered asynchronously.</p><button className="secondary" onClick={notifications.reload}>Refresh notifications</button></div>
    <ErrorMessage error={notifications.error}/>{notifications.loading?<Loading/>:notifications.data?.length?<div className="stack">{notifications.data.map(n=><article className="panel" key={n.eventId}><h3>{n.message}</h3><a href={'#/orders/'+n.orderId}>View order {n.orderId.slice(0,8)} →</a><p><small>{new Date(n.createdAt).toLocaleString()}</small></p></article>)}</div>:!notifications.error&&<Empty>No notifications yet. They may arrive shortly after checkout.</Empty>}
  </>;
}
