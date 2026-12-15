import { useQuery } from '@tanstack/react-query';
import { useWatch } from 'react-hook-form';
import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { ArrowRight, ChevronLeft, Clock3, Plus } from 'lucide-react';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { ApiError, queryString } from './api';
import { useData, useWrite } from './data';
import { useSession } from './session';
import { type Action, type Detail, type Payload, type Purchase, type Revision, type Task, type Timeline, statuses } from './contracts';
import { Badge, date, Empty, ErrorMessage, Heading, inr, label, Loading, Pager, useConfirm } from './ui';

const size = 20;
const revoked = (error: unknown) => error instanceof ApiError && [401,403,404].includes(error.status);
export const purchaseSchema = z.object({
  workflowCode: z.string().regex(/^[A-Z][A-Z0-9_]{0,63}$/, 'Choose a request type.'),
  amount: z.string().regex(/^\d+(\.\d{1,2})?$/, 'Enter an INR amount with up to two decimal places.')
    .refine((value) => Number(value) > 0 && Number(value) <= 10_000_000_000_000, 'Enter a positive amount up to 10 trillion INR.'),
  purpose: z.string().trim().min(1,'Enter a purchase purpose.').max(500),
});
type FormFields = z.infer<typeof purchaseSchema>;

export function Purchases() {
  const {user} = useSession();
  const [status,setStatus] = useState('');
  const [page,setPage] = useState(0);
  const result = useData<Purchase[]>('/requests' + queryString({page,size,status}), 12000);
  return <><Heading title="Purchase requests" subtitle="Open a request to see its approval route, revision history and audit timeline."
    action={user?.roles.includes('REQUESTER') && <Link className="button" to="/requests/new"><Plus size={18}/> New purchase</Link>}/>
    <section className="panel table-panel"><div className="panel-toolbar"><h2>Request register</h2>
      <label>Status<select value={status} onChange={(event) => {setStatus(event.target.value); setPage(0);}}><option value="">All statuses</option>{statuses.map((item) => <option key={item} value={item}>{label(item)}</option>)}</select></label>
    </div><ErrorMessage error={result.error}/>{result.isPending ? <Loading/> : result.data?.length ? <div className="table-scroll"><table>
      <thead><tr><th>Reference</th><th>Workflow</th><th>Status</th><th>Updated</th><th><span className="sr-only">Actions</span></th></tr></thead>
      <tbody>{result.data.map((request) => <tr key={request.requestId}><td><Link to={`/requests/${request.requestId}`}>{request.publicReference}</Link></td>
        <td>{request.workflowName}</td><td><Badge value={request.status}/></td><td>{date(request.updatedAt)}</td><td><Link aria-label={`Open ${request.publicReference}`} to={`/requests/${request.requestId}`}><ArrowRight size={17}/></Link></td></tr>)}</tbody>
      </table></div> : !result.error && <Empty title="No requests found" text="Requests will appear here once you have records in this status."/>}
      <Pager page={page} size={size} count={result.data?.length ?? 0} change={setPage}/></section></>;
}

type Preview={versionId:string;stages:{name:string;role:string;scope:string;slaSeconds:number|null;available:boolean}[]};
function useRoutePreview(code='',amount='',correctionId?:string){
  const session=useSession();
  const [settled,setSettled]=useState('');
  useEffect(()=>{
    const timer=setTimeout(()=>setSettled(amount),300);
    return ()=>clearTimeout(timer);
  },[amount]);
  const valid=!!code && purchaseSchema.shape.amount.safeParse(amount).success;
  const query=useQuery({queryKey:[session.user?.id,'route-preview',code,amount,correctionId],
    enabled:valid&&amount===settled,retry:false,staleTime:0,
    queryFn:({signal})=>session.request<Preview>('/requests/preview',{method:'POST',signal,
      body:{workflowCode:code,correctionId,payload:{amount:Number(amount),currency:'INR',purpose:'Route preview'}}})});
  return {...query,valid,waiting:amount!==settled||query.isFetching};
}
type RouteQuery=ReturnType<typeof useRoutePreview>;
function isReady(route:RouteQuery){
  return route.valid&&!route.waiting&&!route.error&&!!route.data?.stages.length&&route.data.stages.every(s=>s.available);
}
function RoutePreview({route,amount}:{route:RouteQuery;amount:string}){
  return <section className="panel route-preview" aria-live="polite"><h2>Expected approval route</h2>
    {!route.valid?<Empty title="Select a request type and enter an amount" text="The approval stages will appear here."/>:
    route.waiting?<Loading/>:route.error?<><ErrorMessage error={route.error}/><button className="text-button" onClick={()=>void route.refetch()}>Refresh route</button></>:
    route.data&&<><p>{inr(Number(amount))} &middot; {route.data.stages.length} approval steps</p>
      <ol className="timeline">{route.data.stages.map((s,n)=><li key={n}>
        <span className="step">{n+1}</span><div><strong>{s.name}</strong>
        <p>{label(s.role)} &middot; {label(s.scope)}</p>
        <p>{s.slaSeconds?'SLA '+s.slaSeconds/3600+' hours':'No SLA deadline'}</p>
        {!s.available&&<div className="feedback error">No eligible approver. Contact your administrator.</div>}</div></li>)}</ol>
      <p>Eligibility is checked again when you submit.</p>
      <button className="text-button" onClick={()=>void route.refetch()}>Refresh route</button></>}
  </section>;
}

export function PurchaseForm({existing}: {existing?: Detail}) {
  const session = useSession();
  const navigate = useNavigate();
  const request = existing?.request;
  const isCorrection = request?.status === 'RETURNED_FOR_CORRECTION';
  const form = useForm<FormFields>({resolver:zodResolver(purchaseSchema), defaultValues:{
    workflowCode: request?.workflowCode ?? '', amount:existing ? String(existing.payload.amount) : '', purpose:existing?.payload.purpose ?? '',
  }});
  const confirm=useConfirm();
  const types=useData<{code:string;name:string;departmentRequired:boolean;version:number}[]>(request?'':'/requests/types');
  const [workflowCode,amount]=useWatch({control:form.control,name:['workflowCode','amount']});
  const route=useRoutePreview(workflowCode,amount,isCorrection?request.requestId:undefined);
  const department=isCorrection?request.departmentName:session.user?.department?.name;
  const save = useWrite(async ({fields,send}: {fields:FormFields;send:boolean}) => {
    const payload: Payload = {amount:Number(fields.amount), currency:'INR', purpose:fields.purpose};
    if (!request) {
      const body = {requestType:'PURCHASE',workflowCode:fields.workflowCode,previewVersionId:send?route.data?.versionId:undefined,payload};
      return send ? session.command<Purchase>('/requests',body) : session.request<Purchase>('/requests/drafts',{method:'POST',body});
    }
    if (isCorrection) return session.command<Purchase>(`/requests/${request.requestId}/resubmissions`, {expectedRevision:request.currentRevision,payload});
    return session.request<Purchase>(`/requests/${request.requestId}`, {method:'PATCH',body:{expectedVersion:request.version,payload}});
  });
  const handle = (event: FormEvent<HTMLFormElement>) => {
    const native = event.nativeEvent as SubmitEvent;
    const send = (native.submitter as HTMLButtonElement | null)?.value === 'submit';
    void form.handleSubmit(async (fields) => {
      try {
        if(send && (!isReady(route) || !await confirm.ask(isCorrection?'Resubmit correction?':'Submit purchase?',
          inr(Number(fields.amount))+' will be sent through '+route.data?.stages.map(stage=>stage.name).join(' / ')+'.')))return;
        const saved = await save.mutateAsync({fields,send});
        navigate(`/requests/${saved.requestId}`, {replace:true,state:{message:isCorrection ? 'Correction resubmitted.' : saved.status === 'DRAFT' ? 'Draft saved.' : 'Purchase submitted.'}});
      } catch { void route.refetch(); }
    })(event);
  };
  return <><Heading title={isCorrection ? 'Correct purchase' : request ? 'Edit purchase draft' : 'New purchase'}
    subtitle={isCorrection ? 'Update the requested information and resubmit using the original policy.' : 'Enter the purchase details to save a draft or start approvals.'}/>
    <div className="columns purchase-layout"><section className="panel"><h2>Purchase details</h2><form className="field-stack" onSubmit={handle} noValidate>
      <ErrorMessage error={save.error}/>
      <div className="membership-line"><small>{isCorrection?'Department at submission':'Approved department'}</small>
        <strong>{department||'Unassigned'}</strong></div>
      {request?<p>Request type &middot; {request.workflowName}</p>:<>
        <label>Request type<select required {...form.register('workflowCode')} disabled={!types.data?.length}>
          <option value="">{types.isPending?'Loading request types...':'Choose a request type'}</option>
          {types.data?.map((t,index)=><option key={t.code} value={t.code}>{t.name}{t.departmentRequired?' (department approval)':''}
            {types.data.filter(x=>x.name===t.name).length>1?' / option '+(index+1):''}</option>)}
        </select><small role="alert">{form.formState.errors.workflowCode?.message}</small></label>
        <ErrorMessage error={types.error}/>
        {types.data?.length===0&&<p role="alert">No published request types are available. Ask your administrator to check membership and workflow configuration.</p>}
      </>}
      
      <label>Amount (INR)<input inputMode="decimal" placeholder="0.00" {...form.register('amount')}/><small role="alert">{form.formState.errors.amount?.message}</small></label>
      <label>Purpose<textarea rows={4} placeholder="What is being purchased and why?" {...form.register('purpose')}/><small role="alert">{form.formState.errors.purpose?.message}</small></label>
      <div className="actions"><Link to={request ? `/requests/${request.requestId}` : '/requests'} className="button secondary">Cancel</Link>
      {!isCorrection && <button className="button secondary" disabled={save.isPending || form.formState.isSubmitting} type="submit" value="draft">Save draft</button>}
      {(!request || isCorrection) && <button className="button" disabled={!isReady(route) || save.isPending || form.formState.isSubmitting} type="submit" value="submit">{isCorrection ? 'Resubmit correction' : 'Submit for approval'}<ArrowRight size={16}/></button>}</div>
    </form></section><RoutePreview route={route} amount={amount}/></div>{confirm.dialog}</>;
}

export function EditPurchase() {
  const {id} = useParams();
  const {user} = useSession();
  const data = useData<Detail>(`/requests/${id}`);
  if (data.isPending) return <Loading/>;
  if (!data.data || revoked(data.error)) return <ErrorMessage error={data.error}/>;
  const {request} = data.data;
  if (request.requesterId !== user?.id || !['DRAFT','RETURNED_FOR_CORRECTION'].includes(request.status)) return <Empty title="This request cannot be edited"/>;
  return <PurchaseForm key={`${id}:${request.version}`} existing={data.data}/>;
}

export function PurchaseDetail() {
  const {id} = useParams();
  const session = useSession();
  const [page,setPage] = useState(0);
  const data = useData<Detail>(`/requests/${id}`, 5000);
  const timeline = useData<Timeline>(data.data ? `/requests/${id}/timeline?page=${page}&size=${size}` : '', 8000);
  const revisions = useData<Revision[]>(data.data ? `/requests/${id}/revisions?page=${page}&size=${size}` : '');
  const draftAmount=data.data?.request.status==='DRAFT'&&data.data.request.requesterId===session.user?.id?String(data.data.payload.amount):'';
  const route=useRoutePreview(data.data?.request.workflowCode,draftAmount);
  const submit = useWrite((body: {expectedVersion:number;previewVersionId?:string}) => session.command<Purchase>(`/requests/${id}/submissions`,body));
  const confirm = useConfirm();
  if (data.isPending) return <Loading/>;
  if (!data.data || revoked(data.error)) return <ErrorMessage error={data.error}/>;
  const {request,payload} = data.data;
  const own = request.requesterId === session.user?.id && session.user.roles.includes('REQUESTER');
  return <><Link className="back" to="/requests"><ChevronLeft size={17}/> Purchase requests</Link>
    <Heading title={payload.purpose || request.publicReference} subtitle={request.publicReference} action={<Badge value={request.status}/>}/>
    <section className="panel detail-grid"><div><small>Purchase amount</small><strong>{typeof payload.amount === 'number' ? inr(payload.amount) : '—'}</strong></div>
      {request.departmentCode&&<div><small>Department at submission</small><strong>{request.departmentCode} &mdash; {request.departmentName}</strong></div>}
      <div><small>Request type</small><strong>{request.workflowName}{request.versionNumber?' / Version '+request.versionNumber:''}</strong></div>
      {request.submittedAt&&<div><small>Submitted</small><strong>{date(request.submittedAt)}</strong></div>}<div><small>Current revision</small><strong>{request.currentRevision ?? 'Draft'}</strong></div>
      <div><small>Last updated</small><strong>{date(request.updatedAt)}</strong></div></section>
    {draftAmount&&<RoutePreview route={route} amount={draftAmount}/>}<ErrorMessage error={submit.error}/>{submit.isSuccess && <div className="toast" role="status">Purchase submitted.</div>}
    {own && ['DRAFT','RETURNED_FOR_CORRECTION'].includes(request.status) && <div className="actions top">
      <Link className="button secondary" to={`/requests/${id}/edit`}>{request.status === 'DRAFT' ? 'Edit draft' : 'Correct and resubmit'}</Link>
      {request.status === 'DRAFT' && <button className="button" disabled={submit.isPending||!isReady(route)} onClick={async () => {
        if (await confirm.ask('Submit purchase?', 'This starts approvals using the active workflow policy.')) submit.mutate({expectedVersion:request.version,previewVersionId:route.data?.versionId},{onError:()=>void route.refetch()});
      }}>Submit for approval</button>}
    </div>}
    <div className="columns"><section className="panel"><h2>Approval route</h2><ErrorMessage error={timeline.error}/>
      {timeline.isPending ? <Loading/> : timeline.data?.tasks.length ? <ol className="timeline">{timeline.data.tasks.map((task) => <li key={task.taskId} className={task.status.toLowerCase()} aria-current={task.status==='OPEN'?'step':undefined}>
        <span className="step">{task.sequence}</span><div><strong>{task.name}</strong><p>{label(task.scope)}</p><p>{label(task.role)} · Revision {task.revision}</p>
          {task.dueAt && <p>Due {date(task.dueAt)}</p>}{task.decision && <p>{label(task.decision.decision)}{task.decision.comment && ` · ${task.decision.comment}`}</p>}
          {task.assigneeId === session.user?.id && session.user.roles.includes('APPROVER') && <Link to={`/tasks/${task.taskId}`}>View assigned task</Link>}
        </div><Badge value={task.status}/></li>)}</ol> : <Empty title="No approval stages yet"/>}</section>
      <section className="panel"><h2>Revision history</h2><ErrorMessage error={revisions.error}/>{revisions.data?.length ? <ul className="plain-list">
        {revisions.data.map((revision) => <li key={revision.revision}><strong>Revision {revision.revision}</strong><span>{date(revision.submittedAt)}</span>
          <p>{typeof revision.payload.amount === 'number' ? inr(revision.payload.amount) : ''} {revision.payload.purpose}</p></li>)}
      </ul> : revisions.isPending ? <Loading/> : <Empty title="No submitted revisions"/>}</section></div>
    <section className="panel"><h2>Audit timeline</h2>{timeline.data?.events.length ? <ul className="plain-list">
      {timeline.data.events.map((event,index) => <li key={`${event.correlationId}-${index}`}><strong>{label(event.action)}</strong><span>{date(event.occurredAt)}</span></li>)}
    </ul> : <Empty title="No audit events"/>}<Pager page={page} size={size} count={Math.max(timeline.data?.tasks.length ?? 0,timeline.data?.events.length ?? 0,revisions.data?.length ?? 0)} change={setPage}/></section>{confirm.dialog}</>;
}

function elapsed(start:string,end?:string) {
  const mins=Math.max(0,Math.floor(((end?Date.parse(end):Date.now())-Date.parse(start))/60000));
  return mins<60?mins+' min':mins<1440?Math.floor(mins/60)+' h':Math.floor(mins/1440)+' days';
}

export function Tasks() {
  const [params,setParams]=useSearchParams();
  const history=params.get('history')==='true';
  const setHistory=(past:boolean)=>setParams(past?{history:'true'}:{});
  const [page,setPage] = useState(0);
  const inbox = useData<Task[]>('/tasks'+queryString({history,page,size}), 8000);
  return <><Heading title="Approval inbox" subtitle="Review assigned purchases and see your previous decisions."/>
    <section className="panel"><div className="tabs" aria-label="Task view">
      <button className={!history ? 'active' : ''} onClick={() => {setHistory(false);setPage(0);}}>Active tasks</button>
      <button className={history ? 'active' : ''} onClick={() => {setHistory(true);setPage(0);}}>Decision history</button></div>
      <ErrorMessage error={inbox.error}/>{inbox.isPending ? <Loading/> : inbox.data?.length ? <ul className="plain-list">
        {inbox.data.map((task) => <li key={task.taskId}><Link to={`/tasks/${task.taskId}`}><strong>{task.name}</strong></Link><Badge value={task.decision?.decision ?? task.status}/>
          <p>{task.purpose} &middot; {task.amount!=null&&inr(task.amount)} &middot; {task.departmentName||'Unassigned'}</p>
          {task.submittedAt&&<p>Submitted {date(task.submittedAt)} &middot; {elapsed(task.submittedAt,task.decision?.decidedAt)} {task.decision?'to decision':'old'}</p>}
          <p><Clock3 size={14}/> {task.dueAt ? `Due ${date(task.dueAt)}` : 'No SLA deadline'}{task.status === 'OPEN' && task.dueAt && new Date(task.dueAt).getTime() <= Date.now() && ' · Overdue'}</p></li>)}
      </ul> : !inbox.error && <Empty title={history ? 'No previous decisions' : 'No active approvals'} text="Assigned tasks appear here when they are ready for your decision."/>}
      <Pager page={page} size={size} count={inbox.data?.length ?? 0} change={setPage}/></section></>;
}
export function TaskDetail() {
  const {id} = useParams();
  const session = useSession();
  const task = useData<Task>(`/tasks/${id}`, 8000);
  const detailPath = task.data?.status === 'OPEN' ? `/requests/${task.data.requestId}` : '';
  const [comment,setComment] = useState('');
  const [problem,setProblem] = useState('');
  const confirm = useConfirm();
  const decide = useWrite((decision: Action) => session.command(`/tasks/${id}/decisions`, {decision,comment:comment.trim()}), detailPath);
  const detail = useData<Detail>(decide.isSuccess ? '' : detailPath);
  async function act(action: Action) {
    if (action !== 'APPROVE' && !comment.trim()) {setProblem('Add a reason or correction instructions.'); return;}
    setProblem('');
    if (await confirm.ask(`${label(action)} this purchase?`, 'Your decision is recorded in the approval history.')) {
      decide.mutate(action, {onError: () => {void task.refetch();}});
    }
  }
  if (task.isPending) return <Loading/>;
  if (!task.data || revoked(task.error)) return <ErrorMessage error={task.error}/>;
  const item = task.data;
  return <><Link className="back" to="/tasks"><ChevronLeft size={17}/> Approval inbox</Link>
    <Heading title={item.name} subtitle={`${label(item.role)} · Stage ${item.sequence} · Revision ${item.revision}`} action={<Badge value={item.status}/>}/>
    {detail.data && <section className="panel"><h2>{detail.data.payload.purpose}</h2><p>{inr(detail.data.payload.amount)} &middot; {detail.data.request.departmentName||'Unassigned'}</p>
      <Link to={`/requests/${item.requestId}`}>View request and approval route <ArrowRight size={16}/></Link></section>}
    <section className="panel"><h2>Decision</h2><p>Due {date(item.dueAt)}{item.status === 'OPEN' && item.dueAt && new Date(item.dueAt).getTime() <= Date.now() ? ' · Overdue' : ''}</p>
      {decide.error instanceof ApiError && decide.error.status===409?<p role="alert">This task has changed. Check your inbox before trying again.</p>:<ErrorMessage error={decide.error}/>}
      {decide.isSuccess && <div className="toast" role="status">Decision recorded.</div>}
      {item.decision && <p><Badge value={item.decision.decision}/> {date(item.decision.decidedAt)} {item.decision.comment}</p>}
      {item.status === 'OPEN' && !decide.isSuccess && <div className="field-stack"><label>Decision comment<textarea value={comment} maxLength={2000} rows={4} onChange={(event) => {setComment(event.target.value);setProblem('');}}/></label>
        {problem && <p className="feedback error" role="alert">{problem}</p>}<div className="actions">
        <button className="button secondary" disabled={decide.isPending} onClick={() => void act('RETURN_FOR_CORRECTION')}>Return for correction</button>
        <button className="button danger" disabled={decide.isPending} onClick={() => void act('REJECT')}>Reject</button>
        <button className="button" disabled={decide.isPending} onClick={() => void act('APPROVE')}>Approve</button></div></div>}
    </section>{confirm.dialog}</>;
}
