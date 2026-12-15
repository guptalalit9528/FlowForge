import { type FormEvent, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useMutation } from '@tanstack/react-query';
import { useData, useWrite } from './data';
import { useSession } from './session';
import { Badge, date, ErrorMessage, Heading } from './ui';
import { Names, NewPassword } from './account-pages';

type Device = {id:string; createdAt:string; expiresAt:string; current:boolean};
export default function Profile() {
  const session=useSession();
  const user=session.user!;
  const navigate=useNavigate();
  const location=useLocation();
  useEffect(()=>{
    if(location.pathname==='/settings/change-password') document.getElementById('current-password')?.focus();
  },[location.pathname]);
  const devices=useData<Device[]>('/auth/sessions',30000);
  const [problem,setProblem]=useState('');
  const save=useMutation({mutationFn:async(body:FormData)=>{
    await session.request('/users/me',{method:'PATCH',body:Object.fromEntries(body)});
    await session.reload();
  }});
  async function end(message:string) {
    await session.logout().catch(()=>session.clear());
    navigate('/login',{replace:true,state:{message}});
  }
  const change=useMutation({mutationFn:async(body:FormData)=>{
    await session.request('/auth/change-password',{method:'POST',body:{
      currentPassword:body.get('currentPassword'),newPassword:body.get('password')}});
    await end('Password changed. Sign in again.');
  }});
  function submit(event:FormEvent<HTMLFormElement>){
    event.preventDefault();
    const body=new FormData(event.currentTarget);
    if(body.get('password')!==body.get('confirmPassword')){setProblem('Passwords must match.');return;}
    setProblem('');
    change.mutate(body);
  }
  const revoke=useWrite((id:string)=>session.request<void>('/auth/sessions/'+id,{method:'DELETE'}));
  const all=useMutation({mutationFn:async()=>{
    await session.request('/auth/logout-all',{method:'POST'});
    await end('All sessions have ended.');
  }});
  return <><Heading title="My profile" subtitle="Account details, password and active sessions."/>
    <section className="panel"><h2>{user.displayName}</h2><p>{user.email} · {user.verifiedAt?'Email verified':'Email not verified'} · Joined {date(user.createdAt)}</p>
      <p>Department ID &middot; {user.department ? <>{user.department.code} &mdash; {user.department.name} (approved)</> :
        user.requestedDepartment ? <>{user.requestedDepartment.code} &mdash; {user.requestedDepartment.name} (requested)</> : 'Unassigned'}</p>
      <Link to="/settings/change-password">Change password</Link><div className="chip-row"><Badge value={user.status}/>{user.roles.map(role=><Badge key={role} value={role}/>)}</div>
      <form className="field-stack narrow" onSubmit={e=>{e.preventDefault();save.mutate(new FormData(e.currentTarget));}}>
        <Names first={user.firstName} last={user.lastName}/>
        <ErrorMessage error={save.error}/>{save.isSuccess&&<div role="status" className="toast">Profile updated.</div>}
        <button className="button" disabled={save.isPending}>Save profile</button>
      </form>
    </section>
    <section className="panel"><h2>Change password</h2><p>Changing your password ends your active sessions.</p>
      <form className="field-stack narrow" onSubmit={submit}>
        <ErrorMessage error={change.error}/><label>Current password<input id="current-password" name="currentPassword" required type="password" autoComplete="current-password"/></label>
        <NewPassword/>{problem&&<small role="alert">{problem}</small>}
        <button className="button" disabled={change.isPending}>Change password</button>
      </form>
    </section>
    <section className="panel"><h2>Active sessions</h2>
      <ErrorMessage error={devices.error||revoke.error||all.error}/>
      <ul className="plain-list">{devices.data?.map(device=><li key={device.id}>
        <strong>{device.current?'This session':'Other session'} · {date(device.createdAt)}</strong><p>Expires {date(device.expiresAt)}</p>
        {!device.current&&<button className="button secondary" disabled={revoke.isPending} onClick={()=>revoke.mutate(device.id)}>Revoke session</button>}
      </li>)}</ul>
      <button className="button danger" disabled={all.isPending} onClick={()=>all.mutate()}>Sign out all devices</button>
    </section></>;
}
