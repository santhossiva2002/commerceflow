import { useEffect, useState } from 'react';
import { ApiFailure, api } from './api';
export const money = (amount: number) => new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(amount);
export const human = (text: string) => text.toLowerCase().replaceAll('_', ' ');
export const stockMessage = (available: number) => available === 0 ? 'Out of stock.' : `Only ${available} left.`;
export function StockBadge({ available }: { available: number }) {
  return <span className={'badge stock ' + (available > 0 ? 'in-stock' : 'out-of-stock')}>{available > 0 ? 'In stock' : 'Out of stock'}</span>;
}
export function ErrorMessage({ error }: { error: unknown }) {
  if (!error) return null;
  const message = error instanceof Error ? error.message : 'Something went wrong.';
  return <div className="notice error" role="alert"><strong>{message}</strong>
    {error instanceof ApiFailure && Object.keys(error.fields).length > 0 && <ul>{Object.entries(error.fields).map(([field,value]) => <li key={field}>{field}: {value}</li>)}</ul>}
  </div>;
}
export function useLoad<T>(path: string) {
  const [data,setData] = useState<T>();
  const [error,setError] = useState<unknown>();
  const [loading,setLoading] = useState(true);
  const [revision,setRevision] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    setLoading(true); setError(undefined);
    api<T>(path, 'GET', undefined, {}, controller.signal).then(setData).catch(e => {
      if (!controller.signal.aborted) setError(e);
    }).finally(() => { if (!controller.signal.aborted) setLoading(false); });
    return () => controller.abort();
  }, [path,revision]);
  return { data,error,loading,setData,reload: () => setRevision(n => n+1) };
}
export function Pager({ page, totalPages, onChange }: { page: number; totalPages: number; onChange: (page: number) => void }) {
  return <div className="pager"><button className="secondary" disabled={page === 0} onClick={() => onChange(page-1)}>Previous</button>
    <span>Page {page+1} of {Math.max(1,totalPages)}</span><button className="secondary" disabled={page+1 >= totalPages} onClick={() => onChange(page+1)}>Next</button></div>;
}
export function Loading() { return <p className="muted" role="status">Loading…</p>; }
export function Empty({ children }: { children: React.ReactNode }) { return <div className="empty">{children}</div>; }
