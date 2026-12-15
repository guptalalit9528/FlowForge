import { test,expect } from '@playwright/test';
import {randomUUID} from 'node:crypto';

test('department policy, blocked tasks and immutable correction route',async({request})=>{
  test.skip(!process.env.FLOWFORGE_DEPARTMENT_SHOTS,'Requires disposable demo stack');
  async function api(path:string,status:number,token?:string,data?:unknown,method=data?'POST':'GET'){
    const result=await request.fetch('/api/v1/'+path,{method,data,headers:{
      ...(token?{Authorization:'Bearer '+token}:{}),'Idempotency-Key':randomUUID()}});
    expect(result.status(),path).toBe(status);
    if(status!==204)return result.json();
  }
  expect((await api('auth/policy',200)).capture).toBe(true);
  const signIn=async(email:string,password=process.env.FLOWFORGE_DEMO_PASSWORD!)=>
    (await api('auth/login',200,undefined,{email,password})).accessToken as string;
  const admin=await signIn(process.env.FLOWFORGE_BOOTSTRAP_ADMIN_EMAIL!,process.env.FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD!);
  const designer=await signIn('workflow-admin@example.invalid');
  await api('admin/readiness',403,designer);
  const code='X'+randomUUID().slice(0,6).toUpperCase();
  const base={name:'Engineering '+code,code,registrationAllowed:false};
  const d=await api('departments',201,admin,base);
  await api('departments',409,admin,{...base,name:code});
  await api('departments',403,designer,base);
  await api('departments/'+d.id+'/members',403,designer);
  const password=randomUUID();
  const register=(departmentId?:string)=>api('auth/register',400,undefined,{firstName:'Test',lastName:'Example',
    email:randomUUID()+'@example.invalid',departmentId,password,confirmPassword:password});
  for(const id of [undefined,'bad-id',randomUUID(),d.id])await register(id);
  await api('departments/'+d.id,200,admin,{...base,registrationAllowed:true,name:'Design '+code},'PUT');
  async function status(active:boolean){await api('departments/'+d.id+'/status',200,admin,{active},'PATCH');}
  await status(false);
  await register(d.id);
  await status(true);
  const other=await api('departments',201,admin,{name:'Team '+code,code:code+'B',registrationAllowed:true});
  const assign=(id:string,departmentId:string)=>api('admin/users/'+id+'/department',204,admin,{departmentId},'PUT');
  async function user(name:string,roles:string[],departmentId:string) {
    const email=name+'-'+code.toLowerCase()+'@example.invalid';
    const account=await api('admin/users',201,admin,{email,displayName:name,password,roles});
    await assign(account.id,departmentId);
    return {id:account.id,email,token:await signIn(email,password)};
  }
  const staff=await user('employee',['REQUESTER','APPROVER','MANAGER'],d.id);
  await api('admin/users/'+staff.id+'/department',403,staff.token,{departmentId:other.id},'PUT');
  const create=(amount:number)=>({amount,currency:'INR',purpose:'Department routing evidence'});
  const submit=(status:number,workflowCode='DEPT_PURCHASE')=>api('requests',status,staff.token,
    {workflowCode,requestType:'PURCHASE',payload:create(8000)});
  await api('admin/readiness',403,staff.token);
  const members=await api('admin/users?role=MANAGER&membership=APPROVED&departmentId='+d.id+'&status=ACTIVE',200,admin);
  expect(members.users.map((u:{id:string})=>u.id)).toEqual([staff.id]);
  const admins=await api('admin/users?role=IDENTITY_ADMIN',200,admin);
  expect(admins.totalElements).toBe(1);
  await api('admin/users/'+admins.users[0].id+'/status',403,admin,{enabled:false},'PATCH');
  await api('admin/users/'+staff.id+'/roles',403,admin,{roles:['IDENTITY_ADMIN']},'PUT');
  await api('requests/types',403,designer);
  const preview=(workflowCode:string,amount:number)=>api('requests/preview',200,staff.token,{workflowCode,payload:create(amount)});
  expect((await preview('DEPT_PURCHASE',8000)).stages[0].available).toBe(false);
  await submit(409,'UNKNOWN_'+code);
  // Only the requester holds the manager role. No unrelated manager may substitute.
  await submit(409);
  const manager=await user('alpha',['APPROVER','MANAGER'],d.id);
  await api('admin/users/'+manager.id+'/status',200,admin,{enabled:false},'PATCH');
  await submit(409);
  await api('admin/users/'+manager.id+'/status',200,admin,{enabled:true},'PATCH');
  for(const [amount,count] of [[8000,1],[25000,2],[80000,3]]){
    const route=await preview('DEPT_PURCHASE',amount);
    expect(route.stages).toHaveLength(count);
    expect(route.stages.every((s:{available:boolean})=>s.available)).toBe(true);
  }
  const ticket=await submit(201);
  const path='requests/'+ticket.requestId;
  const revision=await api(path+'/revisions',200,staff.token);
  const replacement=await user('beta',['APPROVER','MANAGER'],d.id);
  await assign(manager.id,other.id);
  const moved=await signIn(manager.email,password);
  const task='tasks/'+ticket.currentTaskId;
  await api(path,404,moved);
  await api(task,404,moved);
  await api(task+'/decisions',403,moved,{decision:'APPROVE'});
  expect((await api('admin/readiness',200,admin)).blocked).toBeGreaterThan(0);
  await api('admin/assignments/'+ticket.currentTaskId+'/recover',403,designer,{});
  await api('admin/assignments/'+ticket.currentTaskId+'/recover',204,admin,{});
  const correction=await api(task+'/decisions',200,replacement.token,{decision:'RETURN_FOR_CORRECTION',comment:'Revise'});
  expect(correction.status).toBe('RETURNED_FOR_CORRECTION');
  await assign(staff.id,other.id);
  staff.token=await signIn(staff.email,password);
  const pinned=await api('requests/preview',200,staff.token,{workflowCode:'DEPT_PURCHASE',correctionId:ticket.requestId,payload:create(8200)});
  expect(pinned.versionId).toBe(ticket.workflowVersionId);
  expect(pinned.stages[0].available).toBe(true);
  const revised=await api(path+'/resubmissions',200,staff.token,{expectedRevision:1,payload:create(8200)});
  expect(revised.workflowVersionId).toBe(ticket.workflowVersionId);
  expect(revised.departmentId).toBe(d.id);
  expect((await api(path+'/revisions',200,staff.token)).find((v:{revision:number})=>v.revision===1)).toEqual(revision[0]);
  expect((await api('tasks/'+revised.currentTaskId,200,replacement.token)).requiredDepartmentId).toBe(d.id);
  const workflow=await api('workflows',201,designer,{code,name:'Specific manager'});
  await submit(409,code);
  const unpublished=await api('admin/readiness',200,admin);
  expect(unpublished.workflows.find((w:{id:string})=>w.id===workflow.id).gaps).toContain('No published version');
  const root='workflows/'+workflow.id;
  const stages=[{sequence:1,name:'Manager',assigneeRole:'MANAGER',scope:'SPECIFIC_DEPARTMENT',departmentId:d.id,when:{operator:'ALWAYS'}}];
  const draft=await api(root+'/drafts',200,designer,{expectedDraftVersion:workflow.draftVersion,stages});
  const version=await api(root+'/publish',200,designer,{expectedDraftVersion:draft.draftVersion});
  const previous=await preview(code,8000);
  const current=await api(root,200,designer);
  const updated=await api(root+'/drafts',200,designer,{expectedDraftVersion:current.draftVersion,stages:[{...stages[0],name:'Revised manager'}]});
  await api(root+'/publish',200,designer,{expectedDraftVersion:updated.draftVersion});
  const command={workflowCode:code,requestType:'PURCHASE',payload:create(8000),previewVersionId:previous.versionId};
  await api('requests',409,staff.token,command);
  command.previewVersionId=(await preview(code,8000)).versionId;
  const key=randomUUID();
  const send=()=>request.post('/api/v1/requests',{headers:{Authorization:'Bearer '+staff.token,'Idempotency-Key':key},data:command});
  const [first,second]=await Promise.all([send(),send()]);
  expect(first.status()).toBe(201);
  expect(second.status()).toBe(201);
  const specific=await first.json();
  expect((await second.json()).requestId).toBe(specific.requestId);
  expect((await api('tasks/'+specific.currentTaskId,200,replacement.token)).requiredDepartmentId).toBe(d.id);
  await status(false);
  await submit(409,code);
  const last=await api(root,200,designer);
  await api(root+'/status',200,designer,{expectedDraftVersion:last.draftVersion},'PATCH');
  expect((await api('requests/types',200,staff.token)).some((c:{code:string})=>c.code===code)).toBe(false);
  await submit(409,code);
  expect((await api(root+'/versions/'+version.workflowVersionId,200,designer)).checksum).toBe(version.checksum);
});
