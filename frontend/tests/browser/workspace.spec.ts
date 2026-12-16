import { expect, test, type Browser, type Page } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

const screenshots = resolve('../reports/verification/screenshots');

async function logIn(browser: Browser, account: string, baseURL?: string) {
  const context=await browser.newContext({baseURL});
  const page=await context.newPage();
  await page.goto('/login');
  if (account === 'requester') await page.screenshot({path:resolve(screenshots,'login.png')});
  const email = page.getByLabel('Email address');
  await expect(email).toBeVisible();
  const picker = page.getByLabel('Demo account');
  if (await picker.isVisible()) {
    await picker.selectOption(`${account}@example.invalid`);
    await expect(email).toHaveValue(`${account}@example.invalid`);
  } else {
    await email.fill(`${account}@example.invalid`);
  }
  await page.getByLabel('Password', {exact:true}).fill(process.env.FLOWFORGE_DEMO_PASSWORD!);
  await page.getByRole('button',{name:'Sign in'}).click();
  try {
    await expect(page.getByRole('heading',{name:/Welcome/})).toBeVisible();
  } catch {
    await page.getByLabel('Password', {exact:true}).clear({timeout:1000}).catch(() => {});
    throw new Error(`Unable to sign in as the synthetic ${account} account.`);
  }
  return page;
}
async function openRequestForm(page:Page, amount:number, title:string) {
  await page.getByRole('navigation').getByText('Purchase requests',{exact:true}).click();
  await page.getByRole('link',{name:'New purchase'}).click();
  await page.getByLabel('Request type').selectOption({label:'Demo purchase approvals'});
  await page.getByLabel('Amount (INR)').fill(String(amount));
  await page.getByLabel('Purpose').fill(title);
  if (amount === 80000) await page.screenshot({path:resolve(screenshots,'purchase-creation.png')});
  await page.getByRole('button',{name:'Submit for approval'}).click();
  await page.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await expect(page.getByRole('heading',{name:title,exact:true})).toBeVisible();
}
async function decision(page:Page, stage:string, title:string, action='Approve', comment='') {
  await page.getByRole('navigation').getByText('Approval inbox',{exact:true}).click();
  const stageLink=page.locator('main li').filter({hasText:title}).getByRole('link',{name:stage,exact:true});
  await expect(stageLink.first()).toBeVisible();
  if (stage === 'Manager review' && title === 'Browser equipment approval') {
    await page.screenshot({path:resolve(screenshots,'approver-inbox.png')});
  }
  await stageLink.first().click();
  await expect(page.getByRole('heading',{name:title,exact:true})).toBeVisible();
  if (comment) await page.getByLabel('Decision comment').fill(comment);
  await page.getByRole('button',{name:action,exact:true}).click();
  await page.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await expect(page.getByText('Decision recorded.')).toBeVisible();
}

test('native backend purchase, role scope, workflow, and evaluation', async ({browser,baseURL}) => {
  test.skip(!process.env.FLOWFORGE_DEMO_PASSWORD, 'Run against a disposable FlowForge demo database.');
  await mkdir(screenshots,{recursive:true});
  const employee=await logIn(browser,'requester',baseURL);
  const manager=await logIn(browser,'manager',baseURL);
  const finance=await logIn(browser,'finance',baseURL);
  const senior=await logIn(browser,'senior',baseURL);
  const failedDetails: number[] = [];
  for (const approver of [manager, finance, senior]) {
    approver.on('response', response => {
      if (/^\/api\/v1\/requests\/[^/]+$/.test(new URL(response.url()).pathname) && !response.ok()) {
        failedDetails.push(response.status());
      }
    });
  }
  const auditor=await logIn(browser,'auditor',baseURL);
  const workflowAdmin=await logIn(browser,'workflow-admin',baseURL);
  const dir=screenshots;
  await employee.screenshot({path:resolve(dir,'overview.png')});
  await expect(employee.getByRole('link',{name:'User administration'})).toHaveCount(0);
  await openRequestForm(employee,80000,'Browser equipment approval');
  await expect(employee.getByRole('heading',{name:'Approval route'})).toBeVisible();
  await decision(manager,'Manager review','Browser equipment approval');
  await decision(finance,'Finance review','Browser equipment approval');
  await decision(senior,'Senior management review','Browser equipment approval');
  await expect(employee.locator('.page-heading .badge')).toHaveText('Approved');
  await expect(employee.getByText('Request approved',{exact:true})).toBeVisible();
  await employee.screenshot({path:resolve(dir,'approved-purchase.png'),fullPage:true});
  await employee.getByRole('navigation').getByText('Notifications',{exact:true}).click();
  await expect(employee.getByText('Purchase approved',{exact:true})).toBeVisible();
  await employee.screenshot({path:resolve(dir,'notifications.png'),fullPage:true});
  await employee.getByRole('button',{name:'Mark all as read'}).click();
  await expect(employee.getByText('Notification status updated.')).toBeVisible();

  await openRequestForm(employee,8000,'Browser single stage');
  await decision(manager,'Manager review','Browser single stage');
  await expect(employee.locator('.page-heading .badge')).toHaveText('Approved');

  await openRequestForm(employee,25000,'Browser two stage rejection');
  await decision(manager,'Manager review','Browser two stage rejection');
  await decision(finance,'Finance review','Browser two stage rejection','Reject','Budget unavailable');
  await expect(employee.locator('.page-heading .badge')).toHaveText('Rejected');

  await openRequestForm(employee,8000,'Browser correction');
  await decision(manager,'Manager review','Browser correction','Return for correction','Add detailed scope');
  await employee.getByRole('link',{name:'Correct and resubmit'}).click();
  await employee.getByLabel('Purpose').fill('Browser corrected purchase');
  await employee.getByRole('button',{name:'Resubmit correction'}).click();
  await employee.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await expect(employee.getByRole('heading',{name:'Browser corrected purchase'})).toBeVisible();
  await expect(employee.getByText('Revision 2',{exact:true})).toBeVisible();
  await decision(manager,'Manager review','Browser corrected purchase');
  await manager.getByRole('navigation').getByText('Approval inbox',{exact:true}).click();
  await manager.getByRole('button',{name:'Decision history'}).click();
  await expect(manager.getByRole('link',{name:'Manager review'}).first()).toBeVisible();

  await auditor.getByRole('navigation').getByText('Operational reports',{exact:true}).click();
  await expect(auditor.getByText('Submitted requests',{exact:true})).toBeVisible();
  await expect(auditor.getByText('Submitted requests',{exact:true}).locator('..').locator('strong')).not.toHaveText('—');
  await auditor.screenshot({path:resolve(dir,'operational-reports.png'),fullPage:true});
  await auditor.getByRole('button',{name:'Stage performance',exact:true}).click();
  await expect(auditor.getByRole('columnheader',{name:'SLA compliance',exact:true})).toBeVisible();
  await auditor.screenshot({path:resolve(dir,'sla-stage-performance.png'),fullPage:true});
  await auditor.getByRole('navigation').getByText('Research evidence',{exact:true}).click();
  const synthetic = process.env.FLOWFORGE_TEST_SYNTHETIC_BASELINE === 'true';
  await expect(auditor.getByText(synthetic ? 'Synthetic benchmark' : 'Historical observation',{exact:true}).first()).toBeVisible();
  await expect(auditor.getByText(synthetic ? 'Synthetic Alpha' : 'DomesticDeclarations',{exact:true})).toBeVisible();
  await auditor.getByRole('navigation').getByText('Cost-benefit calculator',{exact:true}).click();
  await auditor.getByRole('button',{name:'Calculate'}).click();
  await expect(auditor.getByText(/Missing inputs:/)).toBeVisible();
  for (const [title,value] of [
    ['Monthly requests','1000'],['Manual active minutes per request','30'],['FlowForge active minutes per request','10'],
    ['Hourly employee cost (INR)','341'],['Monthly software cost (INR)','5000'],['Monthly maintenance (INR)','0'],
    ['Implementation cost (INR)','50000'],['Recovered-time utilization (%)','100'],
  ]) await auditor.getByLabel(title,{exact:true}).fill(value);
  await auditor.getByRole('button',{name:'Calculate'}).click();
  await expect(auditor.getByText('1,140%',{exact:true})).toBeVisible();
  await auditor.screenshot({path:resolve(dir,'financial-calculator.png'),fullPage:true});

  await workflowAdmin.getByRole('navigation').getByText('Workflows',{exact:true}).click();
  await workflowAdmin.getByLabel('Workflow code').fill('BROWSER_TEST');
  await workflowAdmin.getByLabel('Workflow name').fill('Browser qualification');
  await workflowAdmin.getByRole('button',{name:'Create workflow'}).click();
  await workflowAdmin.getByRole('button',{name:'Save workflow draft'}).click();
  await workflowAdmin.getByRole('button',{name:'Publish saved draft'}).click();
  await workflowAdmin.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await workflowAdmin.getByRole('button',{name:'Version 1'}).click();
  await workflowAdmin.getByRole('button',{name:'Save workflow draft'}).click();
  await workflowAdmin.getByRole('button',{name:'Publish saved draft'}).click();
  await workflowAdmin.getByRole('dialog').getByRole('button',{name:'Confirm',exact:true}).click();
  await expect(workflowAdmin.getByRole('button',{name:'Version 2'})).toBeVisible();
  await workflowAdmin.screenshot({path:resolve(dir,'workflow-editor.png'),fullPage:true});
  await auditor.getByRole('navigation').getByText('Workflows',{exact:true}).click();
  await expect(auditor.getByRole('link',{name:'Browser qualification'})).toBeVisible();

  await employee.setViewportSize({width:390,height:844});
  await employee.getByRole('button',{name:'Open navigation'}).focus();
  await employee.keyboard.press('Enter');
  await expect(employee.getByRole('navigation').getByText('Purchase requests',{exact:true})).toBeVisible();
  await employee.keyboard.press('Tab');
  await employee.getByRole('navigation').getByText('Overview',{exact:true}).click();
  await expect(employee.getByRole('heading',{name:/Welcome/})).toBeVisible();
  await employee.screenshot({path:resolve(dir,'mobile-overview.png'),fullPage:true});
  await employee.evaluate(() => {history.pushState({},'', '/users');window.dispatchEvent(new PopStateEvent('popstate'));});
  await expect(employee.getByRole('heading',{name:'Access restricted'})).toBeVisible();
  expect(failedDetails, 'Approvers should not reload inaccessible request details').toEqual([]);
});
