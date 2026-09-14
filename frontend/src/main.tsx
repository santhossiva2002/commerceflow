import React, { useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { AuthPage, AuthProvider, useAuth } from './auth';
import { Catalogue, ProductDetail } from './catalogue';
import { CartPage } from './cart';
import { OrderDetail, OrdersPage, NotificationsPage } from './orders';
import { AdminCatalogue } from './admin';
import './styles.css';

class ErrorBoundary extends React.Component<{children:React.ReactNode},{failed:boolean}> {
  state={failed:false};
  static getDerivedStateFromError() { return {failed:true}; }
  render() { return this.state.failed?<div className="notice error" role="alert">This view could not load. <a href="#/catalogue" onClick={()=>this.setState({failed:false})}>Return to catalogue</a> or refresh the page.</div>:this.props.children; }
}
function App() {
  const [route,setRoute]=useState(location.hash.slice(1)||'/catalogue');
  const {session,logout}=useAuth();
  useEffect(()=>{const changed=()=>{setRoute(location.hash.slice(1)||'/catalogue');window.scrollTo(0,0);};window.addEventListener('hashchange',changed);return()=>window.removeEventListener('hashchange',changed);},[]);
  const privateRoute=route.startsWith('/cart')||route.startsWith('/orders')||route.startsWith('/admin')||route.startsWith('/notifications');
  const adminRoute=route.startsWith('/admin');
  let content:React.ReactNode;
  if(privateRoute&&!session) content=<section className="panel auth-card"><h1>Log in to continue</h1><p>Your account keeps your cart and order history together.</p><a className="button" href="#/login">Log in</a></section>;
  else if(adminRoute&&session?.role!=='ADMIN') content=<div className="notice error" role="alert">Administrator access is required.</div>;
  else if(route==='/login'||route==='/register') content=<AuthPage register={route==='/register'}/>;
  else if(route==='/cart') content=<CartPage/>;
  else if(route==='/orders') content=<OrdersPage/>;
  else if(route==='/notifications') content=<NotificationsPage/>;
  else if(route==='/admin/orders') content=<OrdersPage admin/>;
  else if(route.startsWith('/admin/orders/')) content=<OrderDetail id={route.split('/')[3]} admin/>;
  else if(route==='/admin') content=<AdminCatalogue/>;
  else if(route.startsWith('/orders/')) content=<OrderDetail id={route.split('/')[2]}/>;
  else if(route.startsWith('/products/')) content=<ProductDetail id={route.split('/')[2]}/>;
  else content=<Catalogue/>;
  return <><a className="skip" href="#main" onClick={e=>{e.preventDefault();document.getElementById('main')?.focus();}}>Skip to content</a><div className="topline">A local commerce demo · All payments are simulated</div>
    <header><a className="brand" href="#/catalogue"><span className="brand-icon">cf</span>CommerceFlow<span className="brand-dot">.</span></a>
      <nav aria-label="Main navigation"><a className={route==='/catalogue'?'active':''} href="#/catalogue">Catalogue</a>
        {session&&<><a href="#/cart">Cart</a><a href="#/orders">Orders</a><a href="#/notifications">Notifications</a></>}
        {session?.role==='ADMIN'&&<><a href="#/admin">Admin catalogue</a><a href="#/admin/orders">Fulfilment</a></>}
      </nav><div className="account-nav">{session?<><small>{session.email}</small><button className="text-button" onClick={()=>{logout();location.hash='/catalogue';}}>Log out</button></>:<><a href="#/login">Log in</a><a className="button small" href="#/register">Join us</a></>}</div></header>
    <main id="main" tabIndex={-1} key={route+':'+session?.id}><ErrorBoundary>{content}</ErrorBoundary></main>
    <footer><a className="brand" href="#/catalogue">CommerceFlow.</a><span>A thoughtful little store. A reliable checkout.</span><small>Portfolio project · Local demonstration</small></footer></>;
}
createRoot(document.getElementById('root')!).render(<React.StrictMode><AuthProvider><App/></AuthProvider></React.StrictMode>);
