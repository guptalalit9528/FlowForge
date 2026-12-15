export type Tokens = { accessToken: string };
type Problem = {detail?: string; code?: string; correlationId?: string};
type RequestOptions = {method?: string; body?: unknown; key?: string; signal?: AbortSignal};

export class ApiError extends Error {
  constructor(public status: number, public problem: Problem) {
    super(problem.detail || (status === 409 ? 'This record changed. Refresh it and try again.' : `Request failed (${status}).`));
  }
}

export function createSession(fetcher: typeof fetch = fetch, onEnd: () => void = () => {}) {
  let credentials: Tokens | null = null;
  let generation = 0;
  let refresh: Promise<void> | null = null;

  function locked<T>(run: () => Promise<T>): Promise<T> {
    return typeof navigator !== 'undefined' && navigator.locks
      ? navigator.locks.request('flowforge-cookie',run) as Promise<T> : run();
  }

  function replace(tokens: Tokens | null) {
    generation++;
    credentials = tokens;
    refresh = null;
  }

  async function send(path: string, options: RequestOptions, access?: string) {
    const headers: Record<string, string> = {Accept: 'application/json'};
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';
    if (path.startsWith('/auth/browser/')) headers['X-FlowForge-Browser']='1';
    if (access) headers.Authorization = `Bearer ${access}`;
    if (options.key) headers['Idempotency-Key'] = options.key;
    return fetcher(`/api/v1${path}`, {method: options.method ?? 'GET', body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      headers, signal: options.signal, cache: 'no-store'});
  }

  async function decode<T>(response: Response): Promise<T> {
    if (!response.ok) {
      let problem: Problem = {};
      try { problem = await response.json(); } catch { /* A proxy can respond without JSON. */ }
      throw new ApiError(response.status, problem);
    }
    if (response.status === 204) return undefined as T;
    return response.json();
  }

  // Only for client-side account isolation. The API validates all JWT claims.
  function sessionId(token:string) {
    const payload=token.split('.')[1];
    if (!payload) return undefined;
    return JSON.parse(atob(payload.replace(/-/g,'+').replace(/_/g,'/'))).sid;
  }

  async function restore() {
    const epoch=generation;
    const next=await locked(async()=>decode<Tokens | undefined>(await send('/auth/browser/refresh',{method:'POST'})));
    if (!next || epoch!==generation) return false;
    replace(next);
    return true;
  }

  function rotate(epoch: number) {
    if (refresh) return refresh;
    const pendingToken = credentials?.accessToken;
    if (!pendingToken) return Promise.reject(new ApiError(401, {detail: 'Please sign in again.'}));
    const pending = locked(async () => {
      if (epoch !== generation) return;
      const next = await decode<Tokens | undefined>(await send('/auth/browser/refresh',{method:'POST'}));
      if (!next || sessionId(next.accessToken) !== sessionId(pendingToken))
        throw new ApiError(401,{detail:'Session changed. Sign in again.'});
      if (epoch === generation) credentials = next;
    })
      .catch((error: unknown) => {
        if (epoch === generation) {
          replace(null);
          onEnd();
        }
        throw error;
      })
      .finally(() => { if (refresh === pending) refresh = null; });
    refresh = pending;
    return pending;
  }

  async function request<T>(path: string, options: RequestOptions = {}) {
    const epoch = generation;
    const initial = credentials?.accessToken;
    let response = await send(path, options, initial);
    if (response.status === 401 && initial && epoch === generation && path !== '/auth/change-password') {
      if (initial === credentials?.accessToken) await rotate(epoch);
      if (epoch === generation && credentials) response = await send(path, options, credentials.accessToken);
      if (response.status === 401 && epoch === generation) {
        replace(null);
        onEnd();
      }
    }
    if (epoch !== generation) throw new ApiError(401, {detail: 'This session has ended.'});
    return decode<T>(response);
  }

  async function signIn(email: string, password: string, remember=false) {
    const epoch = generation;
    const tokens = await locked(async()=>decode<Tokens>(await send('/auth/browser/login'+(remember?'?remember=true':''), {method: 'POST', body: {email, password}})));
    if (epoch === generation) replace(tokens);
  }

  async function signOut() {
    const epoch = generation;
    try { await locked(async()=>decode<void>(await send('/auth/browser/logout', {method:'POST'}))); }
    finally { if (epoch === generation) { replace(null); onEnd(); } }
  }

  return {request, restore, signIn, signOut, replace};
}

export function commandKeys(makeKey = () => crypto.randomUUID()) {
  const pending = new Map<string, string>();
  return {
    get: (path: string, body: unknown) => {
      const signature = JSON.stringify([path, body]);
      const key = pending.get(signature) ?? makeKey();
      pending.set(signature, key);
      return key;
    },
    finish: (path: string, body: unknown) => pending.delete(JSON.stringify([path, body])),
    clear: () => pending.clear(),
  };
}

export function queryString(filters: Record<string, string | number | undefined | boolean>) {
  const params = new URLSearchParams();
  Object.entries(filters).forEach(([name, value]) => { if (value !== undefined && value !== '') params.set(name, String(value)); });
  return params.size ? `?${params}` : '';
}
