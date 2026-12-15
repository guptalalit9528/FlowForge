import { useEffect, useState, type FormEvent } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { useQuery, useMutation } from '@tanstack/react-query';
import type { DepartmentOption } from './contracts';
import { Brand } from './shell';
import { ErrorMessage } from './ui';
import { useSession } from './session';

type Policy = {enabled:boolean; approval:boolean; verification:boolean; recovery:boolean; capture:boolean};
export function usePolicy(){
  const session=useSession();
  return useQuery({queryKey:['registration-policy'],queryFn:()=>session.request<Policy>('/auth/policy')});
}

export function authTheme(){
  const theme=localStorage.getItem('flowforge-theme');
  return 'login-layout'+(theme==='dark'||(!theme && window.matchMedia('(prefers-color-scheme: dark)').matches)?' night':'');
}

export function passwordHelp(value:string){
  if([...value].length<12 || !value.trim()) return 'Use at least 12 characters.';
  if(new TextEncoder().encode(value).length>72) return 'Use at most 72 UTF-8 bytes.';
  if(new Set(value).size<5 || /^(password|qwerty|123456)/i.test(value)) return 'Choose a less predictable phrase.';
  return '';
}

export function NewPassword(){
  const [visible,show]=useState(false);
  const [password,setPassword]=useState('');
  const [confirm,setConfirm]=useState('');
  const help=passwordHelp(password);
  return <>
    <label htmlFor="new-password">New password</label>
    <div className="login-password">
      <input name="password" id="new-password" required type={visible?'text':'password'} autoComplete="new-password"
        onChange={e=>{setPassword(e.target.value);e.target.setCustomValidity(passwordHelp(e.target.value));}}
        aria-describedby="strength"/>
      <button className="button secondary" type="button" aria-label={visible?'Hide passwords':'Show passwords'} onClick={()=>show(!visible)}>{visible?'Hide':'Show'}</button>
    </div>
    <small id="strength" aria-live="polite">{help || (password.length>=16?'Long passphrase':'Meets requirements. A longer phrase is better.')}</small>
    <label>Confirm password<input name="confirmPassword" required type={visible?'text':'password'} autoComplete="new-password"
      onChange={e=>setConfirm(e.target.value)} aria-invalid={!!confirm && password!==confirm}/></label>
    {confirm && password!==confirm && <small role="alert">Passwords must match.</small>}
  </>;
}

export function Names({first,last}:{first?:string;last?:string}){
  return <div className="name-fields"><label>First name<input name="firstName" autoComplete="given-name" defaultValue={first} maxLength={79} required/></label>
    <label>Last name<input name="lastName" autoComplete="family-name" defaultValue={last} maxLength={79} required/></label></div>;
}

const actions:Record<string,string>={
  register:'Create account','verify-email':'Verify email','resend-verification':'Resend verification',
  'forgot-password':'Send reset link','reset-password':'Reset password','pending-approval':'Approval pending'
};

export function AccountPage(){
  const session=useSession();
  const policy=usePolicy();
  const location=useLocation();
  const mode=location.pathname.slice(1);
  const register=mode==='register', reset=mode==='reset-password', verify=mode==='verify-email';
  const options=useQuery({
    queryKey:['registration-departments'],enabled:register && !!policy.data?.enabled,
    queryFn:()=>session.request<DepartmentOption[]>('/auth/registration/departments'),
  });
  const [token]=useState(()=>location.hash.slice(1));
  useEffect(()=>{
    if(token && (verify||reset)) window.history.replaceState(window.history.state,'',window.location.pathname);
  },[token,verify,reset]);
  const [problem,setProblem]=useState('');
  const action=useMutation({mutationFn:(body:Record<string,string>)=>
    session.request<{status:string}|undefined>('/auth/'+mode,{method:'POST',body})});
  function submit(e:FormEvent<HTMLFormElement>){
    e.preventDefault();
    const body=Object.fromEntries(new FormData(e.currentTarget)) as Record<string,string>;
    if(body.password!==body.confirmPassword){setProblem('Passwords must match.');return;}
    if(verify||reset) body.token=token;
    setProblem('');
    action.mutate(body,{onSuccess:()=>{
      if(reset && session.user) session.clear();
    }});
  }
  const pending=action.data?.status==='PENDING'||mode==='pending-approval';
  const sent=action.data?.status==='VERIFY'||mode==='forgot-password'||mode==='resend-verification';
  const success=pending?'Your account needs administrator approval. Check back after your administrator reviews it.':
    reset?'Password updated. Sign in again on each device.':verify?'Email verified. You can sign in now.':
    sent?'If the address is eligible, check your inbox for a single-use link. Already registered? Sign in or request a new link.':
    'Registration received. Sign in with your account.';
  return <div className={authTheme()}><section className="login-story"><Brand/><div><h1>Your FlowForge account</h1>
    <p>Manage purchases and follow each approval from your workspace.</p></div></section>
    <section className="login-main"><form className="login-form" onSubmit={submit}>
      <h2>{pending?'Approval pending':actions[mode]}</h2>
      <ErrorMessage error={policy.error}/>
      {action.isSuccess||pending ? <div className="toast" role="status">{success}</div> :
        policy.isPending ? <p>Loading…</p> : register&&!policy.data?.enabled?<p>Self-registration is closed. Contact your administrator.</p> :
        (verify||reset)&&!token ? <p>Open the complete link from your email.</p> :
        <>
          {register && <><p>New accounts start as requesters.{policy.data?.approval?' Administrator approval is required.':''}</p><Names/></>}
          {verify && <p>Confirm that this email address belongs to you.</p>}
          {!verify&&!reset&&<label>Email address<input required name="email" type="email" autoComplete="email" maxLength={254}/></label>}
          {register && <>
            <label>Department ID<select required name="departmentId" defaultValue="" disabled={!options.data?.length}>
              <option value="" disabled>{options.isPending?'Loading departments...':'Choose your department'}</option>
              {options.data?.map(d=><option key={d.id} value={d.id}>{d.code} &mdash; {d.name}</option>)}
            </select></label>
            <ErrorMessage error={options.error}/>
            {options.data?.length===0 && <p role="status">No departments are open for registration. Contact your administrator.</p>}
            {(options.error || options.data?.length===0 || action.error) && <button type="button" className="text-button" onClick={()=>void options.refetch()}>Reload departments</button>}
          </>}
          {(register||reset)&&<NewPassword/>}
          {problem && <small role="alert">{problem}</small>}
          <ErrorMessage error={action.error}/>
          <button className="button" disabled={action.isPending || (register && !options.data?.length)}>{action.isPending?'Please wait…':actions[mode]}</button>
        </>}
      {policy.data?.capture && sent && action.isSuccess && <p>Local demo only. Open <a href={import.meta.env.VITE_MAILPIT_URL || 'http://127.0.0.1:8025'} target="_blank" rel="noreferrer">Mailpit</a> for your email. No external email is sent.</p>}
      {(verify||register)&&policy.data?.verification&&<Link to="/resend-verification">Resend verification</Link>}
      {reset&&<Link to="/forgot-password">Request another reset link</Link>}
      <Link to="/login">Back to sign in</Link>
    </form></section></div>;
}
