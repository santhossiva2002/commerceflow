import { useState } from 'react';
import type { FormEvent } from 'react';
import { api } from './api';
import type { Product, Category, Page, Stock } from './types';
import { Empty, ErrorMessage, Loading, Pager, money, useLoad } from './ui';

export function AdminCatalogue() {
  const [page,setPage]=useState(0),[selected,setSelected]=useState<Product>(),[category,setCategory]=useState<Category>(),[stockId,setStockId]=useState<number>();
  const [busy,setBusy]=useState(false),[error,setError]=useState<unknown>(),[message,setMessage]=useState('');
  const products=useLoad<Page<Product>>('/admin/products?page='+page+'&size=10');
  const categories=useLoad<Category[]>('/categories');
  async function saveProduct(e:FormEvent<HTMLFormElement>) {
    e.preventDefault();setBusy(true);setError(undefined);setMessage('');
    const form=e.currentTarget, data=new FormData(form);
    const body={name:data.get('name'),sku:data.get('sku'),price:Number(data.get('price')),categoryId:Number(data.get('categoryId'))};
    try { await api('/products'+(selected?'/'+selected.id:''),selected?'PUT':'POST',body);setSelected(undefined);form.reset();products.reload();setMessage('Product saved. New products start with zero stock.'); }
    catch(e){setError(e);}finally{setBusy(false);}
  }
  async function saveCategory(e:FormEvent<HTMLFormElement>) {
    e.preventDefault();setBusy(true);setError(undefined);setMessage('');
    const form=e.currentTarget,data=new FormData(form);
    try { await api('/categories'+(category?'/'+category.id:''),category?'PUT':'POST',{name:data.get('name'),slug:data.get('slug')});setCategory(undefined);form.reset();categories.reload();setMessage('Category saved.'); }
    catch(e){setError(e);}finally{setBusy(false);}
  }
  async function deactivate(product:Product) {
    setBusy(true);setError(undefined);setMessage('');
    try { await api('/products/'+product.id,'DELETE');products.reload();if(selected?.id===product.id)setSelected(undefined);setMessage('Product deactivated. Order history is preserved.'); }
    catch(e){setError(e);}finally{setBusy(false);}
  }
  return <><div className="page-title"><span className="eyebrow">ADMINISTRATION</span><h1>Manage the collection</h1><p>Products, categories, and available stock.</p></div><ErrorMessage error={error||products.error||categories.error}/>{message&&<div className="notice" role="status">{message}</div>}
    <div className="admin-grid"><section className="panel"><h2>{selected?'Edit product #'+selected.id:'Create product'}</h2>
      <form key={'product-'+(selected?.id??'new')} onSubmit={saveProduct}>
        <label>Product name<input name="name" maxLength={200} required defaultValue={selected?.name}/></label>
        <label>SKU<input name="sku" maxLength={100} pattern="[ A-Za-z0-9._-]+" required defaultValue={selected?.sku}/></label>
        <div className="two"><label>Price (INR)<input name="price" type="number" min=".01" max="9999999999.99" step=".01" required defaultValue={selected?.price}/></label>
        <label>Product category<select name="categoryId" key={selected?.categoryId+'-'+categories.data?.length} required defaultValue={selected?.categoryId}>{categories.data?.map(c=><option value={c.id} key={c.id}>{c.name}</option>)}</select></label></div>
        <div className="actions"><button disabled={busy||!categories.data?.length}>Save product</button>{selected&&<button type="button" className="secondary" onClick={()=>setSelected(undefined)}>Cancel edit</button>}</div>
      </form></section>
      <section className="panel"><h2>{category?'Edit category':'Create category'}</h2><form key={'category-'+(category?.id??'new')} onSubmit={saveCategory}>
        <label>Category name<input name="name" maxLength={100} required defaultValue={category?.name}/></label>
        <label>Category slug<input name="slug" maxLength={100} pattern="[a-z0-9]+(-[a-z0-9]+)*" placeholder="desk-essentials" required defaultValue={category?.slug}/></label>
        <small>Lowercase letters, digits and hyphens. Slugs must be unique.</small><div className="actions"><button disabled={busy}>Save category</button>{category&&<button type="button" className="secondary" onClick={()=>setCategory(undefined)}>Cancel edit</button>}</div>
      </form><div className="category-chips">{categories.data?.map(c=><button className="chip" key={c.id} onClick={()=>setCategory(c)}>{c.name} · Edit</button>)}</div></section></div>
    <section className="panel inventory-table"><h2>Products & stock</h2>{products.loading?<Loading/>:products.data?.content.length?<div className="table-scroll"><table><thead><tr><th>Product</th><th>Price</th><th>Status</th><th>Actions</th></tr></thead><tbody>{products.data.content.map(p=><tr key={p.id}><td><strong>{p.name}</strong><br/><small>{p.sku} · #{p.id}</small></td><td>{money(p.price)}</td><td><span className="badge">{p.active?'Active':'Inactive'}</span></td><td><div className="actions"><button className="secondary" onClick={()=>setSelected(p)}>Edit</button><button className="secondary" onClick={()=>setStockId(p.id)}>Stock</button><button className="text-button danger" disabled={busy||!p.active} onClick={()=>deactivate(p)}>Deactivate</button></div></td></tr>)}</tbody></table></div>:!products.error&&<Empty>Create the first product above.</Empty>}
      {products.data&&<Pager page={page} totalPages={products.data.totalPages} onChange={setPage}/>}</section>
    {stockId!==undefined&&<StockEditor key={stockId} id={stockId}/>}
  </>;
}
function StockEditor({id}:{id:number}) {
  const stock=useLoad<Stock>('/admin/inventory/'+id);
  const [busy,setBusy]=useState(false),[error,setError]=useState<unknown>(),[message,setMessage]=useState('');
  async function adjust(e:FormEvent<HTMLFormElement>) {
    e.preventDefault();setBusy(true);setError(undefined);setMessage('');
    const form=e.currentTarget,data=new FormData(form);
    try { stock.setData(await api<Stock>('/admin/inventory/'+id+'/adjustments','POST',{delta:Number(data.get('delta')),reason:data.get('reason')}));form.reset();setMessage('Stock adjusted and audit recorded.'); }
    catch(e){setError(e);}finally{setBusy(false);}
  }
  return <section className="panel stock-editor"><h2>Stock for product #{id}</h2><ErrorMessage error={error||stock.error}/>{message&&<div className="notice" role="status">{message}</div>}
    {stock.loading?<Loading/>:stock.data&&<p>On hand: <strong>{stock.data.onHand}</strong> · Reserved: <strong>{stock.data.reserved}</strong> · Available: <strong>{stock.data.available}</strong></p>}
    <form onSubmit={adjust}><div className="two"><label>Stock change<input name="delta" type="number" min="-1000000" max="1000000" required placeholder="10 or -2"/></label><label>Audit reason<input name="reason" maxLength={200} required placeholder="Initial stock / damaged items"/></label></div><button disabled={busy}>Adjust stock</button></form></section>;
}
