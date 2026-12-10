import { useState } from 'react';
import type { FormEvent } from 'react';
import { ApiFailure, api } from './api';
import { useAuth } from './auth';
import type { Product, Category, Page } from './types';
import { Empty, ErrorMessage, Loading, Pager, StockBadge, money, stockMessage, useLoad } from './ui';

export function Catalogue() {
  const [query,setQuery] = useState(''), [page,setPage] = useState(0);
  const categories = useLoad<Category[]>('/categories');
  const products = useLoad<Page<Product>>('/products?size=12&page=' + page + query);
  function filter(e:FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const params = new URLSearchParams();
    new FormData(e.currentTarget).forEach((value,key) => { if (String(value)) params.set(key, String(value)); });
    setPage(0); setQuery('&' + params.toString());
  }
  return <>
    <section className="hero"><div><span className="eyebrow">COMMERCEFLOW / THE COLLECTION</span><h1>Everyday essentials.<br/>A considered collection.</h1><p>Find your next favourite. Browse, compare, and make it yours.</p></div><div className="hero-mark" aria-hidden="true">cf<span>carefully selected</span></div></section>
    <section className="catalogue-layout"><aside className="panel filters"><h2>Find your fit</h2><form onSubmit={filter}>
      <label>Search<input name="search" placeholder="Name or SKU" maxLength={200}/></label>
      <label>Category<select name="categoryId"><option value="">All categories</option>{categories.data?.map(c => <option key={c.id} value={c.id}>{c.name}</option>)}</select></label>
      <div className="two"><label>Min price<input name="minPrice" type="number" min="0" step=".01"/></label><label>Max price<input name="maxPrice" type="number" min="0" step=".01"/></label></div>
      <label>Sort by<select name="sort"><option value="id">Featured</option><option value="price">Price: low to high</option><option value="-price">Price: high to low</option><option value="name">Name</option><option value="-createdAt">Newest first</option></select></label>
      <button>Apply filters</button></form><ErrorMessage error={categories.error}/></aside>
      <div><div className="section-line"><h2>The catalogue</h2><span className="muted">{products.data?.totalElements ?? 0} products</span></div>
        <ErrorMessage error={products.error}/>{products.loading ? <Loading/> : products.data?.content.length ? <div className="product-grid">{products.data.content.map((p,index) => <a className="product-card" href={'#/products/' + p.id} key={p.id}>
          <div className={'product-art tone-' + index%4} aria-hidden="true"><span>{p.name.split(' ').slice(0,2).map(w=>w[0]).join('')}</span><small>{categories.data?.find(c=>c.id===p.categoryId)?.name ?? 'Collection'}</small></div>
          <div className="product-info"><small>{p.sku}</small><h3>{p.name}</h3><StockBadge available={p.availableQuantity}/><div><strong>{money(p.price)}</strong><span aria-hidden="true">↗</span></div></div></a>)}</div> : !products.error && <Empty>No products match. Try a different filter.</Empty>}
        {products.data && <Pager page={page} totalPages={products.data.totalPages} onChange={setPage}/>}
      </div></section>
  </>;
}
export function ProductDetail({ id }: { id:string }) {
  const product = useLoad<Product>('/products/' + id);
  const { session } = useAuth();
  const [busy,setBusy] = useState(false), [error,setError] = useState<unknown>(), [added,setAdded] = useState(false);
  async function add(e:FormEvent<HTMLFormElement>) {
    e.preventDefault(); setError(undefined); setAdded(false);
    const quantity = Number(new FormData(e.currentTarget).get('quantity'));
    if (!product.data) return;
    if (quantity > product.data.availableQuantity) { setError(new Error(stockMessage(product.data.availableQuantity))); return; }
    setBusy(true);
    try { await api('/cart/items/' + id, 'PUT', { quantity }); setAdded(true); }
    catch(e) { setError(e); if (e instanceof ApiFailure && e.status === 409) product.reload(); }
    finally { setBusy(false); }
  }
  return <><a className="back" href="#/catalogue">← Back to catalogue</a><ErrorMessage error={product.error}/>{product.loading ? <Loading/> : product.data && <section className="detail-grid">
    <div className="product-art large" aria-hidden="true"><span>{product.data.name.split(' ').slice(0,2).map(w=>w[0]).join('')}</span></div>
    <div className="panel"><span className="eyebrow">{product.data.sku}</span><h1>{product.data.name}</h1><p className="price">{money(product.data.price)}</p><StockBadge available={product.data.availableQuantity}/><p className="muted">{product.data.availableQuantity} available. Items in your cart do not reserve stock. Final availability and prices are checked at checkout.</p>
      <ErrorMessage error={error}/>{added && <div className="notice" role="status">Cart quantity updated. <a href="#/cart">View cart →</a></div>}
      {session ? <form onSubmit={add}><label>Quantity<input name="quantity" type="number" min="1" max="99" defaultValue="1" required disabled={busy || product.data.availableQuantity === 0}/></label><button disabled={busy || product.data.availableQuantity === 0}>{busy?'Updating…':'Set cart quantity'}</button></form> : product.data.availableQuantity > 0 ? <a className="button" href="#/login">Log in to add to cart</a> : <button disabled>Out of stock</button>}
      <button className="secondary" disabled={busy} onClick={()=>{setAdded(false); product.reload();}}>Refresh availability</button>
    </div></section>}</>;
}
