import {test,expect} from '@playwright/test';
import {randomUUID} from 'node:crypto';

test('release organization coverage and authorized decisions',async({request,baseURL})=>{
  test.skip(process.env.FLOWFORGE_RELEASE_UAT!=='isolated','Explicit isolated fixture only');
  test.setTimeout(420000);
  expect(baseURL).toBe('http://127.0.0.1:18090');
  async function api(path:string,status:number,token?:string,data?:unknown,method=data?'POST':'GET'){
    for(let attempt=0;attempt<5;attempt++){
      const res=await request.fetch('/api/v1/'+path,{method,data,headers:{
        ...(token?{Authorization:'Bearer '+token}:{}),'Idempotency-Key':randomUUID()}});
      if(path==='auth/login'&&res.status()===429){
        await new Promise(resolve=>setTimeout(resolve,62000-Date.now()%60000));
        continue;
      }
      expect(res.status(),path).toBe(status);
      if(status!==204)return res.json();
      return;
    }
    throw Error('Login window unavailable');
  }
  expect((await api('auth/policy',200)).capture).toBe(true);
  async function user(name:string,password=process.env.FLOWFORGE_DEMO_PASSWORD){
    const email=name+'@example.invalid';
    const token=(await api('auth/login',200,undefined,{email,password})).accessToken as string;
    const me=await api('auth/me',200,token);
    return {token,id:me.id,dept:me.department,roles:me.roles};
  }
  const finance=await user('finance'),senior=await user('senior'),audit=await user('auditor');
  const admin=await user('identity-admin',process.env.FLOWFORGE_BOOTSTRAP_ADMIN_PASSWORD);
  const designer=await user('workflow-admin');
  const manager=(n:number)=>user(n===1?'z-it-manager':n===2?'z-hr-manager':'zz-manager-'+String(n).padStart(3,'0'));
  const it=await manager(1),hr=await manager(2);
  const run=randomUUID().slice(0,8);
  const workflowCode='DEPT_PURCHASE';
  const payload=(amount:number,name:string)=>({amount,currency:'INR',purpose:'Synthetic RC '+run+' '+name+' '+amount});
  const decide=(id:string,token:string,decision='APPROVE')=>api('tasks/'+id+'/decisions',200,token,{decision,comment:'Synthetic UAT'});
  const published=await api('workflows/published-definitions?size=100',200,audit.token);
  const def=published.find((d:{code:string})=>d.code===workflowCode);
  const [version]=await api('workflows/'+def.id+'/versions',200,audit.token);
  expect(version.versionNumber).toBe(1);
  await api('workflows',403,audit.token,{code:'FORBIDDEN',name:'Forbidden'});
  await api('admin/readiness',403,audit.token);
  for(let n=1;n<=10;n++){
    const suffix=String(n).padStart(3,'0'),code='DEPT-'+suffix;
    const person=await user('zz-requester-'+suffix);
    const boss=n===1?it:n===2?hr:await manager(n);
    expect(person.dept.code).toBe(code);
    expect(person.roles).toEqual(['REQUESTER']);
    expect(boss.dept.code).toBe(code);
    expect(boss.roles.sort()).toEqual(['APPROVER','MANAGER']);
    expect((await api('requests/types',200,person.token)).some((t:{code:string})=>t.code===workflowCode)).toBe(true);
    const submit=async(amount:number)=>{
      const body={workflowCode,payload:payload(amount,code)};
      const preview=await api('requests/preview',200,person.token,body);
      expect(preview.versionId).toBe(version.workflowVersionId);
      expect(preview.stages.every((s:{available:boolean})=>s.available)).toBe(true);
      return api('requests',201,person.token,{...body,requestType:'PURCHASE',previewVersionId:preview.versionId});
    };
    for(const [amount,levels] of [[8000,1],[25000,2],[80000,3]]){
      const purchase=await submit(amount);
      const path='requests/'+purchase.requestId;
      const {tasks}=await api(path+'/timeline',200,person.token);
      const people=[boss,finance,senior].slice(0,levels);
      expect(tasks.map((t:{assigneeId:string})=>t.assigneeId)).toEqual(people.map(p=>p.id));
      expect(tasks.map((t:{scope:string})=>t.scope)).toEqual(['SAME_DEPARTMENT','ORGANIZATION_WIDE','ORGANIZATION_WIDE'].slice(0,levels));
      expect(tasks[0].requiredDepartmentId).toBe(person.dept.id);
      expect(tasks[0].dueAt).toBeTruthy();
      const other=n===1?hr:it;
      await api(path,404,other.token);
      await api('tasks/'+tasks[0].taskId+'/decisions',403,other.token,{decision:'APPROVE'});
      await api('tasks/'+tasks[0].taskId+'/decisions',403,audit.token,{decision:'APPROVE'});
      for(const [i,p] of people.entries())await decide(tasks[i].taskId,p.token);
      expect((await api(path+'/status',200,person.token)).status).toBe('APPROVED');
      expect((await api(path+'/timeline',200,audit.token)).tasks.every((t:{decision:{decision:string}})=>t.decision.decision==='APPROVE')).toBe(true);
    }
    if(n===1){
      const rejected=await submit(8000);
      expect((await decide(rejected.currentTaskId,boss.token,'REJECT')).status).toBe('REJECTED');
      const returned=await submit(8000);
      expect((await decide(returned.currentTaskId,boss.token,'RETURN_FOR_CORRECTION')).status).toBe('RETURNED_FOR_CORRECTION');
      const history=await api('tasks?history=true&size=50',200,boss.token);
      expect(history.some((t:{taskId:string})=>t.taskId===rejected.currentTaskId)).toBe(true);
      const testPassword=randomUUID(),name='rc-lifecycle-'+run;
      const fixture=await api('admin/users',201,admin.token,{displayName:'Synthetic lifecycle',email:name+'@example.invalid',password:testPassword,roles:['REQUESTER']});
      const path='admin/users/'+fixture.id;
      const first=await user(name,testPassword);
      await api(path+'/roles',200,admin.token,{roles:['REQUESTER','APPROVER']},'PUT');
      await api('auth/me',401,first.token);
      const second=await user(name,testPassword);
      await api(path+'/status',200,admin.token,{enabled:false},'PATCH');
      await api('auth/me',401,second.token);
      const flow=await api('workflows',201,designer.token,{code:'RC_'+run.toUpperCase(),name:'Synthetic RC '+run});
      const root='workflows/'+flow.id;
      const stages=[{sequence:1,name:'Local manager',assigneeRole:'MANAGER',scope:'SAME_DEPARTMENT',slaHours:24,when:{operator:'ALWAYS'}},
        {sequence:2,name:'Finance',assigneeRole:'FINANCE',scope:'ORGANIZATION_WIDE',slaHours:24,when:{operator:'GTE',field:'amount',value:10000}}];
      const publish=async(expectedDraftVersion:number)=>{
        const draft=await api(root+'/drafts',200,designer.token,{expectedDraftVersion,stages});
        const expected={expectedDraftVersion:draft.draftVersion};
        expect((await api(root+'/validate',200,designer.token,expected)).valid).toBe(true);
        return api(root+'/publish',200,designer.token,expected);
      };
      const v1=await publish(flow.draftVersion);
      const old=await api('requests',201,person.token,{workflowCode:flow.code,requestType:'PURCHASE',payload:payload(8000,'pinned')});
      await decide(old.currentTaskId,boss.token);
      const revisions='requests/'+old.requestId+'/revisions';
      const baseline=await api(revisions,200,audit.token);
      stages[0].slaHours=36;
      const v2=await publish((await api(root,200,designer.token)).draftVersion);
      expect(v2.versionNumber).toBe(2);
      expect((await api(root+'/versions/'+v1.workflowVersionId,200,audit.token)).checksum).toBe(v1.checksum);
      expect(await api(revisions,200,audit.token)).toEqual(baseline);
    }
    console.log('PASS',code,'8000 / 25000 / 80000, scoped manager and denied cross-department decisions');
  }
});
