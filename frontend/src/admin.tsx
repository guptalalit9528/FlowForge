import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { ArrowDown, ArrowUp, Plus, Trash2 } from 'lucide-react';
import { type Account, type AccountPage, businessRoles, type Operator, type Role, type Route, type Stage, type Workflow, type WorkflowVersion } from './contracts';
import { departmentName } from './departments';
import type { DepartmentOption } from './contracts';
import { useData, useWrite } from './data';
import { useSession } from './session';
import { Badge, date, Empty, ErrorMessage, Heading, label, Loading, Pager, useConfirm } from './ui';

export function Workflows() {
  const session = useSession();
  const admin = !!session.user?.roles.includes('WORKFLOW_ADMIN');
  const [page,setPage] = useState(0);
  const list = useData<Pick<Workflow,'id'|'code'|'name'|'status'>[]>(`/workflows${admin ? '' : '/published-definitions'}?page=${page}&size=20`);
  const navigate=useNavigate();
  const create = useWrite((body: {code:string;name:string}) => session.request<Workflow>('/workflows',{method:'POST',body}));
  return <><Heading title="Workflows" subtitle="Manage purchase approval policies and immutable published versions."/>
    {admin && <section className="panel"><h2>Create workflow definition</h2><ErrorMessage error={create.error}/>
      <form className="inline-form" onSubmit={(event) => {
        event.preventDefault();
        const form=new FormData(event.currentTarget);
        create.mutate({code:String(form.get('code')).trim().toUpperCase(),name:String(form.get('name')).trim()},
          {onSuccess:(workflow) => navigate(`/workflows/${workflow.id}`)});
      }}><label>Workflow code<input name="code" required maxLength={64} placeholder="PURCHASE"/></label>
        <label>Workflow name<input name="name" maxLength={160} required/></label>
        <button className="button" disabled={create.isPending}><Plus size={17}/> Create workflow</button></form></section>}
    <section className="panel"><h2>{admin ? 'Workflow definitions' : 'Published workflows'}</h2><ErrorMessage error={list.error}/>
      {list.isPending ? <Loading/> : list.data?.length ? <ul className="plain-list">{list.data.map((item) => <li key={item.id}>
        <Link to={`/workflows/${item.id}`}><strong>{item.name}</strong></Link><Badge value={item.status}/><p>{item.code}</p>
      </li>)}</ul> : !list.error && <Empty title="No workflows available"/>}
      <Pager page={page} size={20} count={list.data?.length ?? 0} change={setPage}/></section></>;
}

const operators: Operator[] = ['ALWAYS','EQ','NE','GT','GTE','LT','LTE'];
const roles = ['MANAGER','FINANCE','SENIOR_MANAGEMENT'] as const;
const firstStage: Stage = {scope:import.meta.env.VITE_DEMO_LOGIN==='true'?'SAME_DEPARTMENT':'ORGANIZATION_WIDE',sequence:1,name:'Manager review',assigneeRole:'MANAGER',slaHours:null,when:{operator:'ALWAYS'}};

export function validateStages(stages: Stage[]) {
  if (!stages.length || stages.length > 30) return 'Configure between one and 30 stages.';
  if (stages[0].assigneeRole !== 'MANAGER' || stages[0].when.operator !== 'ALWAYS') return 'The first stage must always require Manager approval.';
  if(stages.some(s=>(s.scope==='SPECIFIC_DEPARTMENT')!==!!s.departmentId)) return 'Select a department for every specific department stage.';
  if (stages.some(({name,when,slaHours}) => !name.trim() || name.length > 160 ||
      (when.operator !== 'ALWAYS' && (!when.value || !Number.isFinite(when.value) || when.value < 0 || !/^\d+(\.\d{1,2})?$/.test(String(when.value)))) ||
      (slaHours !== null && (!Number.isInteger(slaHours) || slaHours < 1 || slaHours > 8760)))) return 'Check stage names, positive INR thresholds and SLA hours.';
  return '';
}

function DraftEditor({workflow}: {workflow: Workflow}) {
  const session = useSession();
  const directory=useData<DepartmentOption[]>('/departments/options');
  const [stages,setStages] = useState<Stage[]>(() => workflow.draft.stages?.map((stage) => ({...stage})) ?? [{...firstStage}]);
  const [message,setMessage] = useState('');
  const [validation,setValidation] = useState('');
  const confirm = useConfirm();
  const operation = useWrite(({suffix,method,body}: {suffix:string;method:string;body:unknown}) =>
    session.request(`/workflows/${workflow.id}${suffix}`,{method,body}));
  const expected={expectedDraftVersion:workflow.draftVersion};
  function replace(index:number, stage:Stage) { setStages((items) => items.map((item,position) => position === index ? stage : item)); }
  function move(index:number, increment:number) {
    const next=[...stages], target=index+increment;
    [next[index],next[target]]=[next[target],next[index]];
    setStages(next);
  }
  function save(event:FormEvent) {
    event.preventDefault(); setMessage('');
    const problem=validateStages(stages);setValidation(problem);
    if (!problem) operation.mutate({suffix:workflow.draft.stages ? '' : '/drafts',method:workflow.draft.stages ? 'PATCH':'POST',
      body:{...expected,stages:stages.map((stage,index) => ({...stage,sequence:index+1}))}}, {onSuccess:() => setMessage('Draft saved.')});
  }
  return <section className="panel"><h2>Sequential stage editor</h2><p>Stage 1 always requires Manager approval. Later stages can compare the request amount.</p>
    <ErrorMessage error={operation.error}/>{validation && <p className="feedback error" role="alert">{validation}</p>}
    {message && <div className="toast" role="status">{message}</div>}
    <form onSubmit={save} className="field-stack">
      {stages.map((stage,index) => <fieldset key={index} className="stage"><legend>Stage {index+1}</legend><div className="stage-grid">
      <label>Stage name<input required value={stage.name} onChange={(event) => replace(index,{...stage,name:event.target.value})}/></label>
      <label>Approval role<select value={stage.assigneeRole} onChange={(event) => replace(index,{...stage,assigneeRole:event.target.value as Stage['assigneeRole']})}>{roles.map((role) => <option key={role} value={role}>{label(role)}</option>)}</select></label>
      <label>Assignment scope<select value={stage.scope??'ORGANIZATION_WIDE'}
        onChange={e=>replace(index,{...stage,scope:e.target.value as Stage['scope'],departmentId:null})}>
        <option value="SAME_DEPARTMENT">Same department</option>
        <option value="ORGANIZATION_WIDE">Organization wide</option>
        <option value="SPECIFIC_DEPARTMENT">Specific department</option></select></label>
      {stage.scope==='SPECIFIC_DEPARTMENT' && <label>Specific department<select required value={stage.departmentId??''}
        onChange={e=>replace(index,{...stage,departmentId:e.target.value})}>
        <option value="">Select department</option>{directory.data?.map(d=><option key={d.id} value={d.id}>{departmentName(d)}</option>)}
      </select><ErrorMessage error={directory.error}/></label>}
      <label>Condition<select value={stage.when.operator} onChange={(event) => {
        const operator=event.target.value as Operator;
        replace(index,{...stage,when:operator === 'ALWAYS' ? {operator} : {operator,field:'amount',value:stage.when.value}});
      }}>{operators.map((operator) => <option key={operator} value={operator}>{operator === 'ALWAYS' ? 'Always' : `Amount ${operator}`}</option>)}</select></label>
      {stage.when.operator !== 'ALWAYS' && <label>Threshold (INR)<input type="number" step="0.01" min="0.01" required value={stage.when.value ?? ''} onChange={(event) =>
        replace(index,{...stage,when:{...stage.when,value:event.target.value ? Number(event.target.value) : undefined}})}/></label>}
      <label>SLA hours<input type="number" min="1" max="8760" value={stage.slaHours ?? ''} onChange={(event) =>
        replace(index,{...stage,slaHours:event.target.value ? Number(event.target.value) : null})}/></label>
      <div className="stage-buttons"><button type="button" className="icon-button" aria-label={`Move stage ${index+1} up`} disabled={index===0} onClick={() => move(index,-1)}><ArrowUp size={16}/></button>
        <button type="button" className="icon-button" aria-label={`Move stage ${index+1} down`} disabled={index===stages.length-1} onClick={() => move(index,1)}><ArrowDown size={16}/></button>
        <button type="button" className="icon-button" aria-label={`Remove stage ${index+1}`} onClick={() => setStages(stages.filter((_,position) => position !== index))}><Trash2 size={16}/></button></div></div>
      </fieldset>)}
      <div className="actions"><button className="button secondary" type="button" disabled={stages.length>=30} onClick={() =>
        setStages([...stages,{...firstStage,sequence:stages.length+1,name:'Finance review',assigneeRole:'FINANCE',scope:'ORGANIZATION_WIDE'}])}><Plus size={17}/> Add stage</button>
      <button className="button" disabled={operation.isPending}>Save workflow draft</button></div>
    </form>
    <div className="actions top">
      <button className="button secondary" disabled={!workflow.draft.stages || operation.isPending} onClick={() =>
        operation.mutate({suffix:'/validate',method:'POST',body:expected},{onSuccess:() => setMessage('Saved draft is valid.')})}>Validate saved draft</button>
      <button className="button" disabled={!workflow.draft.stages || operation.isPending} onClick={async () => {
        if (await confirm.ask('Publish workflow?', 'The saved draft becomes immutable and active for new requests.'))
          operation.mutate({suffix:'/publish',method:'POST',body:expected});
      }}>Publish saved draft</button>
      {workflow.status === 'ACTIVE' && <button className="button danger" disabled={operation.isPending} onClick={async () => {
        if (await confirm.ask('Retire workflow?', 'New requests cannot use this workflow until a new version is published.'))
          operation.mutate({suffix:'/status',method:'PATCH',body:expected});
      }}>Retire workflow</button>}
    </div>{confirm.dialog}</section>;
}
export function WorkflowDetail() {
  const {id}=useParams();
  const session=useSession();
  const admin=!!session.user?.roles.includes('WORKFLOW_ADMIN');
  const workflow=useData<Workflow>(admin ? `/workflows/${id}` : '');
  const [page,setPage]=useState(0);
  const departments=useData<DepartmentOption[]>('/departments/options?activeOnly=false');
  function scopeText(s:Pick<Stage,'scope'|'departmentId'>){
    const target=departments.data?.find(d=>d.id===s.departmentId);
    return label(s.scope??'ORGANIZATION_WIDE')+(s.departmentId?' / '+(target?departmentName(target):s.departmentId):'');
  }
  const history=useData<WorkflowVersion[]>(`/workflows/${id}/versions?page=${page}&size=20`);
  const [selected,setSelected]=useState<WorkflowVersion | null>(null);
  const preview=useWrite((amount:number) => session.request<Route>(`/workflows/${id}/versions/${selected?.workflowVersionId}/preview`,
    {method:'POST',body:{amount,currency:'INR',purpose:'Route preview'}}));
  return <><Heading title={workflow.data?.name ?? 'Workflow versions'} subtitle={workflow.data?.code ?? 'Review published policies.'}/>
    {admin && (workflow.isPending ? <Loading/> : workflow.data ? <DraftEditor key={workflow.data.draftVersion} workflow={workflow.data}/> : <ErrorMessage error={workflow.error}/>)}
    <section className="panel"><h2>Published version history</h2><ErrorMessage error={history.error}/>
      {history.isPending ? <Loading/> : history.data?.length ? <ul className="plain-list">
        {history.data.map((version) => <li key={version.workflowVersionId}><button className="text-button" onClick={() => {setSelected(version);preview.reset();}}>Version {version.versionNumber}</button><span>{date(version.publishedAt)}</span></li>)}
      </ul> : !history.error && <Empty title="No published versions"/>}
      <Pager page={page} size={20} count={history.data?.length ?? 0} change={setPage}/>
      {selected && <div className="subsection"><h3>Version {selected.versionNumber}</h3><p className="break">Checksum {selected.checksum}</p>
        <ol className="plain-list">{selected.policy.stages.map((stage) => <li key={stage.sequence}><strong>{stage.name ?? label(stage.assigneeRole ?? stage.role ?? 'Stage')}</strong>
          <span>{stage.when.operator === 'ALWAYS' ? 'Always' : `Amount ${stage.when.operator} ${stage.when.value}`}</span><p>{scopeText(stage)}</p><p>{stage.slaHours ? `${stage.slaHours} SLA hours` : 'No SLA deadline'}</p></li>)}</ol>
        {admin && <form className="inline-form" onSubmit={(event) => {event.preventDefault();preview.mutate(Number(new FormData(event.currentTarget).get('amount')));}}>
          <label>Preview amount (INR)<input name="amount" type="number" step="0.01" min="0.01" required/></label><button className="button secondary" disabled={preview.isPending}>Preview route</button></form>}
        <ErrorMessage error={preview.error}/>{preview.data && <div className="feedback" role="status">{preview.data.stages.map((stage) => stage.name+' ('+scopeText(stage)+')').join(' → ')}</div>}</div>}
    </section></>;
}
function RolePicker({roles: selected, change}: {roles:Role[];change:(next:Role[])=>void}) {
  return <fieldset className="role-options"><legend>Business roles</legend>{businessRoles.map((role) => <label key={role}><input type="checkbox" checked={selected.includes(role)}
    onChange={(event) => change(event.target.checked ? [...selected,role] : selected.filter((item) => item!==role))}/>{label(role)}</label>)}</fieldset>;
}
export function Users(){
  const [params]=useSearchParams();
  return <UserDirectory key={params.toString()} params={params}/>;
}
function UserDirectory({params}:{params:URLSearchParams}) {
  const session=useSession();
  const [page,setPage]=useState(0);
  const [selected,setSelected]=useState<Role[]>([]);
  const directory=useData<DepartmentOption[]>('/departments/options?activeOnly=false');
  const [departmentId,setDepartment]=useState(()=>params.get('departmentId')||'');
  const [q,search]=useState('');
  const [status,filter]=useState(params.get('status')||'');
  const [role,setRole]=useState('');
  const [verification,setVerification]=useState('');
  const [membership,setMembership]=useState(params.get('membership')||'');
  const users=useData<AccountPage>(`/admin/users?page=${page}&size=20&q=${encodeURIComponent(q)}&status=${encodeURIComponent(status)}&departmentId=${encodeURIComponent(departmentId)}&role=${role}&verification=${verification}&membership=${encodeURIComponent(membership)}`);
  const create=useWrite((body:{displayName:string;email:string;password:string;roles:Role[]}) => session.request<Account>('/admin/users',{method:'POST',body}));
  function save(event:FormEvent<HTMLFormElement>) {
    event.preventDefault();const target=event.currentTarget;const fields=new FormData(target);
    create.mutate({displayName:String(fields.get('name')),email:String(fields.get('email')),password:String(fields.get('password')),roles:selected},
      {onSuccess:() => {target.reset();setSelected([]);}});
  }
  return <><Heading title="User administration" subtitle="Create accounts and manage their business roles."/>
    <section className="panel"><h2>Create account</h2><ErrorMessage error={create.error}/>{create.isSuccess && <div className="toast" role="status">Account created.</div>}
      <form className="field-stack" onSubmit={save}><div className="inline-form"><label>Display name<input name="name" required maxLength={160}/></label>
      <label>Email address<input name="email" type="email" required maxLength={254}/></label>
      <label>Initial password<input name="password" type="password" minLength={12} maxLength={72} autoComplete="new-password" required/></label></div>
      <RolePicker roles={selected} change={setSelected}/><div><button className="button" disabled={create.isPending}>Create account</button></div></form></section>
    <section className="panel"><h2>Accounts</h2><div className="inline-form">
      <label>Search users<input type="search" value={q} onChange={e=>{search(e.target.value);setPage(0);}}/></label>
      <label>Filter by department<select value={departmentId} onChange={e=>{setDepartment(e.target.value);setPage(0);}}>
        <option value="">All departments</option>{directory.data?.map(d=><option key={d.id} value={d.id}>{departmentName(d)}</option>)}
      </select></label>
      <label>Role<select value={role} onChange={e=>{setRole(e.target.value);setPage(0);}}>
          <option value="">Any role</option>{[...businessRoles,'IDENTITY_ADMIN'].map(r=><option key={r} value={r}>{label(r)}</option>)}</select></label>
        <label>Email verification<select value={verification} onChange={e=>{setVerification(e.target.value);setPage(0);}}>
          <option value="">Any</option><option value="VERIFIED">Verified</option><option value="UNVERIFIED">Unverified</option></select></label>
        <label>Membership<select value={membership} onChange={e=>{setMembership(e.target.value);setPage(0);}}>
          <option value="">Any</option>{['APPROVED','REQUESTED','UNASSIGNED'].map(m=><option key={m} value={m}>{label(m)}</option>)}</select></label>
        <label>Account status<select value={status} onChange={e=>{filter(e.target.value);setPage(0);}}>
        <option value="">All accounts</option>{['VERIFY','PENDING','ACTIVE','DISABLED','REJECTED'].map(s=><option key={s}>{s}</option>)}
      </select></label></div><ErrorMessage error={users.error}/>{users.isPending ? <Loading/> : users.data?.users.length ? <ul className="plain-list">
      {users.data.users.map((user) => <li key={user.id}><Link to={`/users/${user.id}`}><strong>{user.displayName}</strong></Link><Badge value={user.status}/><p>{user.email} &middot; {departmentName(user.department??user.requestedDepartment)}</p><p>{user.verifiedAt?'Verified email':'Email not verified'} &middot; {user.roles.map(label).join(', ')}</p></li>)}
    </ul> : !users.error && <Empty title="No accounts"/>}<Pager page={page} size={20} count={users.data?.users.length ?? 0} total={users.data?.totalElements} change={setPage}/></section></>;
}
function UserEditor({account}: {account:Account}) {
  const session=useSession();
  const [selected,setSelected]=useState(account.roles);
  const confirm=useConfirm();
  const update=useWrite(({method,suffix,body}:{method:string;suffix:string;body:unknown}) =>
    session.request<unknown>(`/admin/users/${account.id}/${suffix}`,{method,body}));
  const directory=useData<DepartmentOption[]>('/departments/options');
  const [departmentId,setDepartment]=useState(account.department?.id??account.requestedDepartment?.id??'');
  const operator=account.roles.includes('IDENTITY_ADMIN');
  return <><Heading title={account.displayName} subtitle={account.email} action={<Badge value={account.status}/>}/>
    <section className="panel"><h2>Account permissions</h2><p>Created {new Date(account.createdAt).toLocaleDateString()} / {account.verifiedAt?'Email verified':'Email not verified'}</p><ErrorMessage error={update.error}/>
    {update.isSuccess && <div className="toast" role="status">Account updated.</div>}
    <div className="subsection"><h3>Department membership</h3>
      <p>{account.department?'Approved':account.requestedDepartment?'Requested':'Unassigned'} &middot; {departmentName(account.department??account.requestedDepartment)}</p>
      <ErrorMessage error={directory.error}/>
      {account.status!=='REJECTED' && <div className="inline-form">
        <label>Department ID<select value={departmentId} onChange={e=>setDepartment(e.target.value)}>
          <option value="">Choose department</option>
          {directory.data?.map(d=><option key={d.id} value={d.id}>{departmentName(d)}</option>)}
        </select></label>
        <button className="button secondary" disabled={!departmentId||update.isPending||departmentId===(account.department??account.requestedDepartment)?.id}
          onClick={async()=>{
            if(await confirm.ask('Change department?', 'Changing approved membership ends active sessions. Review affected assignments.'))
              update.mutate({method:'PUT',suffix:'department',body:{departmentId}});
          }}>{account.status==='PENDING'||account.status==='VERIFY'?'Update requested department':'Assign department'}</button>
      </div>}
    </div>
    {operator ? <p>This account is a protected identity operator.</p> : <>
      {['VERIFY','PENDING','REJECTED'].includes(account.status) ? <div className="actions">
        {account.status==='PENDING' && <button className="button" disabled={update.isPending} onClick={()=>update.mutate({method:'POST',suffix:'review',body:{approve:true}})}>Approve registration</button>}
        {account.status!=='REJECTED' && <button className="button danger" disabled={update.isPending} onClick={async()=>{
          if(await confirm.ask('Reject registration?',account.email)) update.mutate({method:'POST',suffix:'review',body:{approve:false}});
        }}>Reject registration</button>}
      </div> : <>
      <p>For department managers, check the approved department, then select both Approver and Manager. Save roles to apply.</p>
      <RolePicker roles={selected} change={setSelected}/>
      <div className="actions top">
        {account.enabled && <button className="button secondary" disabled={update.isPending} onClick={()=>update.mutate({method:'DELETE',suffix:'sessions',body:undefined})}>Revoke sessions</button>}<button className="button" disabled={update.isPending} onClick={async () => {
        if (await confirm.ask('Replace business roles?', 'The account will need to sign in again.')) update.mutate({method:'PUT',suffix:'roles',body:{roles:selected}});
      }}>Save roles</button><button className="button secondary" disabled={update.isPending} onClick={async () => {
        if (await confirm.ask(account.enabled ? 'Deactivate account?' : 'Activate account?', 'This changes whether the user can sign in.'))
          update.mutate({method:'PATCH',suffix:'status',body:{enabled:!account.enabled}});
      }}>{account.enabled ? 'Deactivate account' : 'Activate account'}</button></div></>}</>}</section>{confirm.dialog}</>;
}
export function UserDetail() {
  const {id}=useParams();
  const user=useData<Account>(`/admin/users/${id}`);
  return user.isPending ? <Loading/> : user.data ? <UserEditor key={id} account={user.data}/> : <ErrorMessage error={user.error}/>;
}
