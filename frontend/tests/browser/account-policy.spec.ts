import { test,expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';

const root='/api/v1/auth/';
test('registration policies, concurrency, replay and session boundaries',async({request})=>{
  const mailbox=process.env.FLOWFORGE_TEST_MAILPIT;
  test.skip(!mailbox,'Requires isolated Mailpit');
  const policy=await (await request.get(root+'policy')).json();
  expect(policy.capture).toBe(true);
  const email='policy-'+randomUUID().slice(0,10)+'@example.invalid';
  const password=randomUUID();
  const directory=await (await request.get(root+'registration/departments')).json();
  const departmentId=directory[0]?.id??randomUUID();
  const form={departmentId,firstName:'Case',lastName:'Test',email,password,confirmPassword:password};
  const post=(path:string,data:unknown)=>request.post(root+path,{data});
  if(!policy.enabled){
    expect((await post('register',form)).status()).toBe(403);
    return;
  }
  if(process.env.FLOWFORGE_TEST_DOMAIN){
    expect((await post('register',{...form,email:'test@different.invalid'})).status()).toBe(400);
  }
  for(const values of [{roles:['IDENTITY_ADMIN']},{email:'invalid'},{password:'short',confirmPassword:'short'},
    {confirmPassword:randomUUID()}]){
    const res=await post('register',{...form,email:randomUUID()+'@example.invalid',...values});
    expect(res.status()).toBe(400);
  }
  const results=await Promise.all([post('register',form),post('register',{...form,email:' '+email.toUpperCase()+' '})]);
  expect(results.map(r=>r.status())).toEqual([200,200]);
  expect(await results[0].json()).toEqual(await results[1].json());
  expect((await post('browser/login',{email,password})).status()).toBe(403);
  expect((await post('login',{email,password})).status()).toBe(403);
  async function latest(count:number){
    let token='';
    await expect.poll(async()=>{
      const inbox=await (await request.get(mailbox+'/api/v1/messages')).json();
      const ids=inbox.messages.filter((item:{To:{Address:string}[]})=>item.To[0].Address===email);
      if(ids.length===count){
        const msg=await (await request.get(mailbox+'/api/v1/message/'+ids[0].ID)).json();
        token=msg.Text.split('#')[1].slice(0,43);
      }
      return ids.length;
    }).toBe(count);
    return token;
  }
  const first=await latest(1);
  expect((await post('resend-verification',{email})).status()).toBe(204);
  const second=await latest(2);
  expect((await post('verify-email',{token:first})).status()).toBe(400);
  if(process.env.FLOWFORGE_TEST_EXPIRY){
    await new Promise(done=>setTimeout(done,2200));
    expect((await post('verify-email',{token:second})).status()).toBe(400);
    return;
  }
  const verify=()=>post('verify-email',{token:second});
  expect((await Promise.all([verify(),verify()])).map(r=>r.status()).sort()).toEqual([200,400]);
  expect((await verify()).status()).toBe(400);
  const admin=await post('login',{email:process.env.FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL,password:process.env.FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD});
  expect(admin.status()).toBe(200);
  const headers={Authorization:'Bearer '+(await admin.json()).accessToken};
  const users=await (await request.get('/api/v1/admin/users?q='+encodeURIComponent(email),{headers})).json();
  expect(users.totalElements).toBe(1);
  expect(users.users[0].roles).toEqual(['REQUESTER']);
  expect(users.users[0].email).toBe(email);
  const user='/api/v1/admin/users/'+users.users[0].id;
  if(policy.approval){
    expect((await post('login',{email,password})).status()).toBe(403);
    expect((await request.post(user+'/review',{headers,data:{approve:true}})).status()).toBe(204);
  }
  const login=await post('login',{email,password});
  expect(login.status()).toBe(200);
  const member={Authorization:'Bearer '+(await login.json()).accessToken};
  expect((await request.put(user+'/roles',{headers:member,data:{roles:['AUDITOR']}})).status()).toBe(403);
  expect((await request.patch('/api/v1/users/me',{headers:member,data:{firstName:'Hi',lastName:'There',roles:['AUDITOR']}})).status()).toBe(400);
  const unknown=await post('forgot-password',{email:randomUUID()+'@example.invalid'});
  const known=await post('forgot-password',{email});
  expect(unknown.status()).toBe(known.status());
  expect(await unknown.text()).toBe(await known.text());
  const reset=await latest(3);
  const newPassword=randomUUID();
  const data={token:reset,password:newPassword,confirmPassword:newPassword};
  expect((await post('reset-password',{...data,token:randomUUID().padEnd(43,'A')})).status()).toBe(400);
  if(process.env.FLOWFORGE_TEST_RESET_EXPIRY){
    await new Promise(done=>setTimeout(done,2200));
    expect((await post('reset-password',data)).status()).toBe(400);
    expect((await request.get(root+'me',{headers:member})).status()).toBe(200);
    return;
  }
  expect((await post('reset-password',data)).status()).toBe(204);
  expect((await post('reset-password',data)).status()).toBe(400);
  expect((await request.get(root+'me',{headers:member})).status()).toBe(401);
  const updated=await post('login',{email,password:newPassword});
  expect(updated.status()).toBe(200);
  const active={Authorization:'Bearer '+(await updated.json()).accessToken};
  expect((await request.delete(user+'/sessions',{headers:active})).status()).toBe(403);
  expect((await request.delete(user+'/sessions',{headers})).status()).toBe(204);
  expect((await request.get(root+'me',{headers:active})).status()).toBe(401);
  expect((await request.patch(user+'/status',{headers,data:{enabled:false}})).status()).toBe(200);
  expect((await post('login',{email,password:newPassword})).status()).toBe(401);
  // The earlier resend belongs to an unknown minute after the intervening work.
  // Start a new server minute and check the entire quota without retrying a request.
  test.setTimeout(200_000);
  const serverTime = Date.parse((await request.get(root+'policy')).headers()['date']);
  expect(Number.isFinite(serverTime)).toBe(true);
  await new Promise(resolve => setTimeout(resolve, 61_000 - serverTime % 60_000));
  for(let i=0;i<3;i++) expect((await post('resend-verification',{email})).status()).toBe(204);
  expect((await post('resend-verification',{email})).status()).toBe(429);
  const rejected='reject-'+randomUUID().slice(0,10)+'@example.invalid';
  expect((await post('register',{...form,email:rejected})).status()).toBe(200);
  const waiting=await (await request.get('/api/v1/admin/users?status=VERIFY&q='+encodeURIComponent(rejected),{headers})).json();
  const review='/api/v1/admin/users/'+waiting.users[0].id+'/review';
  expect((await request.post(review,{headers,data:{approve:true}})).status()).toBe(400);
  expect((await request.post(review,{headers,data:{approve:false}})).status()).toBe(204);
  expect((await post('login',{email:rejected,password})).status()).toBe(401);
});
