import { createContext, useContext, useEffect, useState } from 'react';
import type { ReactNode, FormEvent } from 'react';
import type { Session } from './types';
import { api, setAccessToken } from './api';
import { ErrorMessage } from './ui';
const Context = createContext<{ session: Session | null; login: (s:Session)=>void; logout: ()=>void }>({ session:null, login:()=>{},logout:()=>{} });
export const useAuth = () => useContext(Context);
export function AuthProvider({ children }: { children: ReactNode }) {
  const [session,setSession] = useState<Session|null>(null);
  const logout = () => { setAccessToken(''); setSession(null); };
  useEffect(() => {
    window.addEventListener('session-expired', logout);
    return () => window.removeEventListener('session-expired', logout);
  }, []);
  useEffect(() => {
    if (!session) return;
    const timeout = setTimeout(logout, session.expiresIn * 1000);
    return () => clearTimeout(timeout);
  }, [session]);
  return <Context.Provider value={{ session, logout, login: s => { setAccessToken(s.accessToken); setSession(s); } }}>{children}</Context.Provider>;
}
export function AuthPage({ register = false }: { register?: boolean }) {
  const { login } = useAuth();
  const [busy,setBusy] = useState(false), [error,setError] = useState<unknown>();
  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault(); setBusy(true); setError(undefined);
    const data = new FormData(e.currentTarget);
    try {
      const session = await api<Session>('/auth/' + (register ? 'register' : 'login'), 'POST', { email:data.get('email'),password:data.get('password') });
      login(session); window.location.hash = '/catalogue';
    } catch(e) { setError(e); } finally { setBusy(false); }
  }
  return <section className="auth-card panel"><span className="eyebrow">YOUR COMMERCEFLOW ACCOUNT</span><h1>{register ? 'Make yourself at home.' : 'Welcome back.'}</h1>
    <p className="muted">Save your cart and keep track of every order.</p><ErrorMessage error={error}/>
    <form onSubmit={submit}><label>Email<input name="email" type="email" maxLength={254} autoComplete="email" required/></label>
      <label>Password<input name="password" type="password" minLength={register ? 10 : 1} maxLength={72} autoComplete={register ? 'new-password':'current-password'} required/></label>
      {register && <small>Use 10–72 characters (at most 72 UTF-8 bytes).</small>}
      <button disabled={busy}>{busy ? 'Please wait…' : register ? 'Create account' : 'Log in'}</button>
    </form><p>{register ? 'Already registered? ' : 'New here? '}<a href={register ? '#/login' : '#/register'}>{register ? 'Log in' : 'Create an account'}</a></p>
  </section>;
}
