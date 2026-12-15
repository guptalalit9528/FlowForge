import { createContext, useContext, useEffect, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { commandKeys, createSession } from './api';
import type { Account } from './contracts';

type Session = ReturnType<typeof createSession> & {
  user: Account | null;
  expired: boolean;
  login: (email: string, password: string, remember?:boolean) => Promise<void>;
  reload: () => Promise<void>;
  command: <T>(path: string, body: unknown) => Promise<T>;
  logout: () => Promise<void>;
  clear: () => void;
};
const Context = createContext<Session | null>(null);

export function SessionProvider({children}: {children: ReactNode}) {
  const cache = useQueryClient();
  const [user, setUser] = useState<Account | null>(null);
  const [expired, setExpired] = useState(false);
  const [keys] = useState(commandKeys);
  const [session] = useState(() => createSession(fetch, () => {
    keys.clear();
    cache.clear();
    setUser(null);
    setExpired(true);
  }));
  const [ready,setReady]=useState(false);
  async function reload() { setUser(await session.request<Account>('/auth/me')); }
  useEffect(()=>{
    const switchSession=(event:StorageEvent)=>{
      if(event.key==='flowforge-session') {
        session.replace(null);
        cache.clear();
        keys.clear();
        setUser(null);
        setExpired(true);
      }
    };
    window.addEventListener('storage',switchSession);
    session.restore().then(async active=>{
      if (active) setUser(await session.request<Account>('/auth/me'));
    }).catch(()=>{session.replace(null);setExpired(true);}).finally(()=>setReady(true));
    return ()=>window.removeEventListener('storage',switchSession);
  },[session,cache,keys]);
  async function login(email: string, password: string, remember=false) {
    setExpired(false);
    try {
      await session.signIn(email, password, remember);
      localStorage.setItem('flowforge-session',crypto.randomUUID());
      const profile = await session.request<Account>('/auth/me');
      cache.clear();
      setUser(profile);
    } catch (error) {
      session.replace(null);
      throw error;
    }
  }
  async function command<T>(path: string, body: unknown) {
    const value = await session.request<T>(path, {method: 'POST', body, key: keys.get(path, body)});
    keys.finish(path, body);
    return value;
  }
  function clear() {
    localStorage.setItem('flowforge-session',crypto.randomUUID());
    session.replace(null);
    keys.clear();
    cache.clear();
    setExpired(false);
    setUser(null);
  }
  async function logout() {
    try { await session.signOut(); } finally { clear(); }
  }
  if (!ready) return <p role="status">Opening workspace...</p>;
  return <Context.Provider value={{...session, reload, user, expired, login, command, logout, clear}}>{children}</Context.Provider>;
}

export function useSession() {
  const session = useContext(Context);
  if (!session) throw new Error('Session provider missing');
  return session;
}
