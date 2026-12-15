import { useEffect, useRef, useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Plus, Users, Pencil } from 'lucide-react';
import type { Account, Department, DepartmentOption } from './contracts';
import { readiness, type ReadinessResult } from './readiness';
import { useData, useWrite } from './data';
import { useSession } from './session';
import { Badge, Empty, ErrorMessage, Heading, Loading, Pager, useConfirm } from './ui';

export const departmentName=(d?:DepartmentOption|null)=>d ? d.code+' — '+d.name : 'Unassigned';

function Editor({item,close}:{item?:Department;close:()=>void}){
  const ref=useRef<HTMLDialogElement>(null);
  const session=useSession();
  useEffect(()=>{ref.current?.showModal();},[]);
  const save=useWrite((body:unknown)=>session.request('/departments'+(item?'/'+item.id:''),{method:item?'PUT':'POST',body}));
  function submit(event:FormEvent<HTMLFormElement>){
    event.preventDefault();
    const fields=new FormData(event.currentTarget);
    save.mutate({...Object.fromEntries(fields),code:String(fields.get('code')).trim().toUpperCase(),
      registrationAllowed:fields.has('registrationAllowed')},{onSuccess:close});
  }
  return <dialog ref={ref} onCancel={close} aria-labelledby="department-title">
    <form onSubmit={submit} className="field-stack">
      <h2 id="department-title">{item?'Edit department':'Create department'}</h2>
      <ErrorMessage error={save.error}/>
      <label>Department ID<input name="code" required readOnly={!!item} defaultValue={item?.code}
        placeholder="DEPT-011" maxLength={32} minLength={2}/><small>Permanent code. Use letters, numbers, hyphens or underscores.</small></label>
      <label>Department name<input name="name" required maxLength={120} defaultValue={item?.name}/></label>
      <label>Description<textarea name="description" maxLength={500} defaultValue={item?.description??''}/></label>
      <label className="check-line"><input type="checkbox" name="registrationAllowed" defaultChecked={item?.registrationAllowed}/> List on registration when active</label>
      <div className="actions"><button className="button secondary" type="button" onClick={close}>Cancel</button>
        <button className="button" disabled={save.isPending}>Save department</button></div>
    </form>
  </dialog>;
}

function Members({id}:{id:string}){
  const [page,setPage]=useState(0);
  const data=useData<Department>('/departments/'+id);
  const list=useData<Account[]>('/departments/'+id+'/members?page='+page+'&size=10');
  return <section className="panel"><h2>{data.data?.name} members</h2>
    <p>Open an account to change its department. <Link to={'/users?departmentId='+id}>Manage users</Link></p>
    <ErrorMessage error={list.error||data.error}/>
    {list.isPending?<Loading/>:<ul className="plain-list">{list.data?.map(person=><li key={person.id}>
      <Link to={'/users/'+person.id}>{person.displayName}</Link><span>{person.email}</span>
      <Badge value={person.enabled?'ACTIVE':'DISABLED'}/></li>)}</ul>}
    {list.data?.length===0&&<Empty title="No approved members on this page"/>}
    <Pager page={page} size={10} count={list.data?.length??0} change={setPage}/>
  </section>;
}

function BlockedAssignments(){
  const session=useSession();
  const [page,setPage]=useState(0);
  const confirm=useConfirm();
  const blocked=useData<{taskId:string;reference:string;stage:string;departmentCode?:string;status:string}[]>('/admin/assignments?page='+page);
  const recover=useWrite((task:string)=>session.request('/admin/assignments/'+task+'/recover',{method:'POST'}));
  return <section className="panel"><h2>Blocked assignments</h2>
    <ErrorMessage error={blocked.error||recover.error}/>
    {recover.isSuccess&&<p role="status">Assignment recovered.</p>}
    {blocked.data?.length===0&&<p>No blocked assignments on this page.</p>}
    <ul className="plain-list">{blocked.data?.map(t=><li key={t.taskId}><strong>{t.stage} / {t.departmentCode??'Organization'}</strong>
      <span>{t.reference} &middot; {t.status}</span>
      <button className="button secondary" disabled={recover.isPending} onClick={async()=>{
        if(await confirm.ask('Reassign this step?', 'Select the first eligible replacement under the original policy and preserve the deadline.')) recover.mutate(t.taskId);
      }}>Recover assignment</button></li>)}</ul>
    <Pager page={page} size={10} count={blocked.data?.length??0} change={setPage}/>{confirm.dialog}
  </section>;
}

export default function Departments(){
  const session=useSession();
  const confirm=useConfirm();
  const [page,setPage]=useState(0);
  const [q,search]=useState('');
  const [edit,setEdit]=useState<{item?:Department}|null>(null);
  const [selected,select]=useState('');
  const [notice,say]=useState('');
  const list=useData<Department[]>('/departments?page='+page+'&size=10&q='+encodeURIComponent(q));
  const checks=useData<ReadinessResult>('/admin/readiness');
  const status=useWrite((item:Department)=>session.request('/departments/'+item.id+'/status',
    {method:'PATCH',body:{active:!item.active}}));
  return <><Heading title="Departments" subtitle="Manage membership, registration and approval routing."
    action={<button className="button" onClick={()=>setEdit({})}><Plus size={16}/> Create department</button>}/>
    <section className="panel">
      <div className="inline-form"><label>Search departments<input type="search" value={q} placeholder="Department ID or name"
        onChange={e=>{search(e.target.value);setPage(0);}}/></label></div>
      <p><Link to="/admin/readiness">Organization readiness</Link> &middot; Search members and assign managers from each department's Users link.</p><ErrorMessage error={list.error||status.error||checks.error}/>
      {notice&&<div className="toast" role="status">{notice}</div>}
      {list.isPending?<Loading/>:list.data?.length?<div className="table-scroll"><table><thead><tr>
        <th>Department ID</th><th>Name</th><th>Status</th><th>Registration</th><th>Members</th><th>Coverage</th><th>Actions</th>
      </tr></thead><tbody>{list.data.map(d=>{const c=checks.data?.departments.find(item=>item.id===d.id);return <tr key={d.id}><td>{d.code}</td>
        <td><strong>{d.name}</strong><p>{d.description}</p></td>
        <td><Badge value={d.active?'ACTIVE':'INACTIVE'}/></td><td>{c?(c.listed?'Open':'Closed'):'...'}</td>
        <td><button className="text-button" aria-label={'Members of '+d.name} onClick={()=>select(d.id)}><Users size={15}/> {d.memberCount}</button>
          {c&&<p>{c.members} active / {c.pending} pending</p>}<Link to={'/users?departmentId='+d.id}>Users</Link></td>
        <td>{c&&<><Badge value={readiness(c)}/><p>{c.managers} managers</p>
          <details><summary>Workflows</summary><p>{c.available.join(', ')||'None fully covered'}</p></details></>}</td>
        <td><div className="actions"><button className="icon-button" aria-label={'Edit '+d.name} onClick={()=>setEdit({item:d})}><Pencil size={16}/></button>
          <button className="text-button" disabled={status.isPending} onClick={async()=>{
            if(await confirm.ask((d.active?'Deactivate ':'Activate ')+d.name+'?', 'Members will be signed out. Inactive departments cannot receive approvals.'))
              status.mutate(d,{onSuccess:()=>say('Department status updated.')});
          }}>{d.active?'Deactivate':'Activate'}</button></div></td>
      </tr>})}</tbody></table></div>:<Empty title="No matching departments"/>}
      <Pager page={page} size={10} count={list.data?.length??0} change={setPage}/>
    </section>
    <BlockedAssignments/>
    {selected&&<Members key={selected} id={selected}/>}
    {edit&&<Editor item={edit.item} close={()=>setEdit(null)}/>}
    {confirm.dialog}
  </>;
}
