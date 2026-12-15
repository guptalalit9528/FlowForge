import { expect,test,type Page,type APIRequestContext } from '@playwright/test';
import {randomUUID} from 'node:crypto';
import {resolve} from 'node:path';
import {mkdir} from 'node:fs/promises';

const mailbox=process.env.FLOWFORGE_TEST_MAILPIT;
const folder=process.env.FLOWFORGE_AUTH_SHOTS;
const root='/api/v1/auth/';
async function capture(page:Page,name:string){
  if(!folder) return;
  await mkdir(folder,{recursive:true});
  await page.screenshot({path:resolve(folder,name+'.png'),fullPage:true});
}
async function link(request:APIRequestContext,email:string,path:string) {
  let fragment='';
  await expect.poll(async()=>{
    const items=await (await request.get(mailbox+'/api/v1/messages')).json();
    for(const item of items.messages){
      if(item.To[0].Address!==email) continue;
      const message=await (await request.get(mailbox+'/api/v1/message/'+item.ID)).json();
      const code=message.Text.split('/'+path+'#')[1]?.slice(0,43);
      if(code){fragment=code;return true;}
    }
    return false;
  }).toBe(true);
  return '/'+path+'#'+fragment;
}
async function password(page:Page,value:string){
  await page.getByLabel('New password',{exact:true}).fill(value);
  await page.getByLabel('Confirm password').fill(value);
}
async function login(page:Page,email:string,secret:string,remember=false){
  await page.goto('/login');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password',{exact:true}).fill(secret);
  if(remember) await page.getByLabel('Remember me').check();
  await page.getByRole('button',{name:'Sign in'}).click();
}
test('account lifecycle through captured mail and real API',async({page,browser,request,baseURL})=>{
  test.skip(!mailbox,'Requires isolated Mailpit');
  const policy=await (await request.get(root+'policy')).json();
  expect(policy.capture).toBe(true);
  const email='case-'+randomUUID().slice(0,8)+'@example.invalid';
  const original=randomUUID(), next=randomUUID();
  await page.goto('/login');
  await expect(page.getByText('Create account',{exact:true})).toBeVisible();
  await capture(page,'login');
  await page.getByText('Create account',{exact:true}).click();
  await page.getByLabel('First name').fill('Asha');
  await page.getByLabel('Last name').fill('Rao');
  await page.getByLabel('Email address').fill(email);
  const department=page.getByLabel('Department ID');
  await expect(department).toHaveAttribute('required','');
  const it=await department.getByRole('option',{name:/DEPT-001/}).getAttribute('value');
  await department.selectOption(it!);
  await password(page,original);
  await capture(page,'registration');
  await page.setViewportSize({width:390,height:844});
  await page.emulateMedia({colorScheme:'dark'});
  await password(page,original+'z');
  await expect.poll(()=>page.evaluate(()=>document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await capture(page,'mobile');
  await password(page,original);
  await page.setViewportSize({width:1280,height:800});
  await page.emulateMedia({colorScheme:'light'});
  await page.getByRole('button',{name:'Create account'}).click();
  await expect(page.getByRole('status')).toContainText('inbox');
  await capture(page,'check-mail');
  await login(page,email,original);
  await expect(page.getByRole('alert')).toContainText('Verify your email');
  const verify=await link(request,email,'verify-email');
  await page.goto(verify);
  await page.getByRole('button',{name:'Verify email'}).click();
  await expect(page.getByRole('status')).toContainText(policy.approval?'administrator':'verified');
  await capture(page,policy.approval?'pending':'verified');
  if(policy.approval){
    await login(page,email,original);
    await expect(page.getByRole('alert')).toContainText('approval');
    const operator=await browser.newPage({baseURL});
    await login(operator,process.env.FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL!,process.env.FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD!);
    await expect(operator.getByRole('heading',{name:/Welcome/})).toBeVisible();
    await operator.goto('/users');
    await operator.getByLabel('Search users').fill(email);
    await operator.getByLabel('Account status').selectOption('PENDING');
    await operator.getByRole('listitem').filter({hasText:email}).getByRole('link',{name:'Asha Rao'}).click();
    await capture(operator,'approval');
    await operator.getByRole('button',{name:'Approve registration'}).click();
    await expect(operator.getByText('Account updated.')).toBeVisible();
    await operator.close();
  }
  await login(page,email,original,true);
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  const cookie=(await page.context().cookies()).find(c=>c.name==='ff_refresh');
  expect(cookie?.httpOnly).toBe(true);
  expect(cookie?.expires).toBeGreaterThan(Date.now()/1000);
  await page.reload();
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  await page.goto('/requests/new');
  await page.getByLabel('Request type').selectOption({label:'Demo purchase approvals'});
  await page.getByLabel('Amount (INR)').fill('3500');
  await page.getByLabel('Purpose').fill('Field team equipment');
  await page.getByRole('button',{name:'Submit for approval'}).click();
  await page.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await expect(page.getByRole('heading',{name:'Approval route'})).toBeVisible();
  await capture(page,'purchase');
  await page.goto('/users');
  await expect(page.getByRole('heading',{name:'Access restricted'})).toBeVisible();
  await page.getByLabel('Sign out').click();
  await expect(page.getByLabel('Email address')).toBeVisible();
  await login(page,email,original);
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  const old=await (await request.post(root+'login',{data:{email,password:original}})).json();
  const headers={Authorization:'Bearer '+old.accessToken};
  expect((await request.get('/api/v1/admin/users',{headers})).status()).toBe(403);
  expect((await request.get(root+'me',{headers})).status()).toBe(200);
  await page.getByLabel('Sign out').click();
  await page.getByText('Forgot password?').click();
  await expect(page.getByRole('heading',{name:'Send reset link'})).toBeVisible();
  await page.getByLabel('Email address').fill(email);
  await page.getByRole('button',{name:'Send reset link'}).click();
  await expect(page.getByRole('status')).toContainText('inbox');
  await page.goto(await link(request,email,'reset-password'));
  await password(page,next);
  await capture(page,'reset');
  await page.getByRole('button',{name:'Reset password'}).click();
  await expect(page.getByRole('status')).toContainText('Password updated');
  expect((await request.get(root+'me',{headers})).status()).toBe(401);
  await login(page,email,original);
  await expect(page.getByRole('alert')).toContainText('Sign-in failed');
  await login(page,email,next);
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  const other=await (await request.post(root+'login',{data:{email,password:next}})).json();
  await page.goto('/settings/profile');
  await expect(page.getByText(/DEPT-001/)).toBeVisible();
  await page.getByLabel('First name').fill('Ashwini');
  await page.getByRole('button',{name:'Save profile'}).click();
  await expect(page.getByText('Profile updated.')).toBeVisible();
  await capture(page,'profile');
  await page.getByRole('button',{name:'Revoke session'}).click();
  await expect(page.getByRole('button',{name:'Revoke session'})).toHaveCount(0);
  expect((await request.get(root+'me',{headers:{Authorization:'Bearer '+other.accessToken}})).status()).toBe(401);
  await page.getByText('Sign out all devices').click();
  await expect(page.getByLabel('Email address')).toBeVisible();
  await page.goto('/settings/profile');
  await expect(page.getByLabel('Email address')).toBeVisible();
  await login(page,email,next);
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  await page.goto('/settings/change-password');
  await page.getByLabel('Current password',{exact:true}).fill(next);
  const changed=randomUUID();
  await password(page,changed);
  await page.getByRole('button',{name:'Change password'}).click();
  await expect(page.getByLabel('Email address')).toBeVisible();
  await login(page,email,changed);
  await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  await page.getByLabel('Sign out').click();
  await expect(page.getByLabel('Email address')).toBeVisible();
});
