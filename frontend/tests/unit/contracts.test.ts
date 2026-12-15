import { duration } from '../../src/reporting';
import { readiness } from '../../src/readiness';
import { describe, expect, test, vi } from 'vitest';
import { ApiError, commandKeys, createSession } from '../../src/api';
import { validateStages } from '../../src/admin';
import { purchaseSchema } from '../../src/purchases';
import { allows } from '../../src/shell';

const json = (data: unknown, status = 200) => new Response(JSON.stringify(data), {status});
describe('authenticated client', () => {
  test('uses one rotation for simultaneous unauthorized responses and preserves the command key', async () => {
    const calls: RequestInit[] = [];
    const original = {accessToken:'old-access', refreshToken:'old-refresh'};
    const next = {accessToken:'new-access', refreshToken:'new-refresh'};
    const fetcher = vi.fn<typeof fetch>(async (path, init) => {
      if (String(path).endsWith('/login')) return json(original);
      if (String(path).endsWith('/refresh')) {
        await Promise.resolve();
        return json(next);
      }
      calls.push(init!);
      const headers = new Headers(init?.headers);
      return headers.get('Authorization') === 'Bearer old-access' ? json({code:'EXPIRED'},401) : json({approved:true});
    });
    const session=createSession(fetcher);
    await session.signIn('employee@example.invalid','fixture password');
    await Promise.all([
      session.request('/requests',{method:'POST',body:{amount:8000},key:'command-1'}),
      session.request('/tasks'),
    ]);
    expect(fetcher.mock.calls.filter(([url])=>String(url).endsWith('/refresh'))).toHaveLength(1);
    expect(calls.filter((call)=>call.method==='POST').map((call)=>new Headers(call.headers).get('Idempotency-Key')))
      .toEqual(['command-1','command-1']);
  });
  test('ends the session when the refresh credential is invalid', async () => {
    const end=vi.fn();
    const fetcher=vi.fn<typeof fetch>(async () => json({detail:'Session revoked'},401));
    const session=createSession(fetcher,end);
    session.replace({accessToken:'test-access'});
    await expect(session.request('/auth/me')).rejects.toBeInstanceOf(ApiError);
    expect(end).toHaveBeenCalledOnce();
  });
  test('keeps a command key for the same failed attempt and changes it after success', () => {
    const generate=vi.fn().mockReturnValueOnce('first').mockReturnValueOnce('second');
    const keys=commandKeys(generate), body={amount:8000};
    expect(keys.get('/requests',body)).toEqual('first');
    expect(keys.get('/requests',body)).toEqual('first');
    keys.finish('/requests',body);
    expect(keys.get('/requests',body)).toEqual('second');
  });
});
describe('workspace roles and input boundaries', () => {
  test('keeps workflow and identity permissions distinct', () => {
    expect(allows(['WORKFLOW_ADMIN'],['IDENTITY_ADMIN'])).toBe(false);
    expect(allows(['AUDITOR'],['WORKFLOW_ADMIN','AUDITOR'])).toBe(true);
  });
  test('accepts INR cents and rejects zero or excess precision', () => {
    const base={workflowCode:'PURCHASE',purpose:'Equipment'};
    expect(purchaseSchema.safeParse({...base,amount:'9999.99'}).success).toBe(true);
    expect(purchaseSchema.safeParse({...base,amount:'10000.001'}).success).toBe(false);
    expect(purchaseSchema.safeParse({...base,amount:'0'}).success).toBe(false);
  });
  test('rejects a conditional first Manager stage', () => {
    expect(validateStages([{sequence:1,name:'Manager',assigneeRole:'MANAGER',slaHours:24,when:{operator:'GT',field:'amount',value:10}}]))
      .toMatch(/first stage/);
  });
});

describe('browser credential transport',()=>{
  test('requests a persistent cookie without sending credentials to storage',async()=>{
    const fetcher=vi.fn<typeof fetch>(async()=>json({accessToken:'short-lived'}));
    const client=createSession(fetcher);
    await client.signIn('case@example.invalid','a test passphrase',true);
    expect(fetcher.mock.calls[0][0]).toBe('/api/v1/auth/browser/login?remember=true');
    expect(new Headers(fetcher.mock.calls[0][1]?.headers).get('X-FlowForge-Browser')).toBe('1');
  });
  test('empty browser sessions remain signed out',async()=>{
    const client=createSession(async()=>new Response(null,{status:204}));
    expect(await client.restore()).toBe(false);
  });
  test('restores an access token without a JSON refresh secret',async()=>{
    const fetcher=vi.fn<typeof fetch>(async()=>json({accessToken:'short-lived'}));
    const client=createSession(fetcher);
    expect(await client.restore()).toBe(true);
    expect(fetcher.mock.calls[0][1]?.body).toBeUndefined();
    await client.request('/auth/me');
    expect(new Headers(fetcher.mock.calls[1][1]?.headers).get('Authorization')).toBe('Bearer short-lived');
  });
});

describe('approval scope',()=>{
  const stage={sequence:1,name:'Department manager',assigneeRole:'MANAGER',slaHours:24,when:{operator:'ALWAYS'}} as const;
  test('requires a target for specific department',()=>{
    expect(validateStages([{...stage,scope:'SPECIFIC_DEPARTMENT'}])).toMatch(/department/);
    expect(validateStages([{...stage,scope:'SPECIFIC_DEPARTMENT',departmentId:crypto.randomUUID()}])).toBe('');
  });
  test('prevents a stale department on a different scope',()=>{
    expect(validateStages([{...stage,scope:'SAME_DEPARTMENT',departmentId:crypto.randomUUID()}])).toMatch(/department/);
    expect(validateStages([{...stage,scope:'ORGANIZATION_WIDE'}])).toBe('');
  });
});

describe('employee purchase and coverage checks',()=>{
  test('requires an explicit type and a purpose',()=>{
    expect(purchaseSchema.safeParse({amount:'8000',workflowCode:'',purpose:'Equipment'}).success).toBe(false);
    expect(purchaseSchema.safeParse({amount:'8000',workflowCode:'PURCHASE',purpose:'  '}).success).toBe(false);
  });
  test('separates missing coverage from closed intake',()=>{
    const d={id:'d',name:'Team',members:2,pending:0,active:true,listed:true,managers:1,available:['Purchase'],gaps:[]};
    expect(readiness(d)).toBe('READY');
    expect(readiness({...d,listed:false})).toBe('WARNING');
    expect(readiness({...d,managers:0})).toBe('CONFIGURATION_REQUIRED');
    expect(readiness({...d,available:[]})).toBe('BLOCKED');
    expect(readiness({...d,active:false})).toBe('INACTIVE');
  });
});

test('formats short decisions and preserves missing values',()=>{
  expect(duration(6.5)).toBe('6.5 s');
  expect(duration(90)).toBe('1.5 min');
  expect(duration(7200)).toBe('2 h');
  expect(duration(null)).toBe('\u2014');
});
