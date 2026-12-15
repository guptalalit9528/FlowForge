import { ArrowRight, LockKeyhole } from 'lucide-react';
import { useState } from 'react';
import { ApiError } from './api';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useSession } from './session';
import { Brand } from './shell';
import { ErrorMessage, Heading } from './ui';
import { authTheme, usePolicy } from './account-pages';
import { useWrite } from './data';

export function Login() {
  const [email, setEmail] = useState('');
  const [visible, setVisible] = useState(false);
  const [edgeSpace, setEdgeSpace] = useState(false);
  const policy = usePolicy();
  const session = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const auth = useWrite((values: {email: string; password: string; remember:boolean}) => session.login(values.email.trim(), values.password,values.remember));
  const error = auth.error instanceof ApiError && auth.error.problem.code === 'AUTHENTICATION_FAILED'
    ? new ApiError(401, {...auth.error.problem, detail: 'Sign-in failed. Check your email and password, including capital letters and spaces.'})
    : auth.error;
  if (session.user) return <Navigate to="/" replace/>;
  return <div className={authTheme()}><section className="login-story"><Brand/><div><LockKeyhole size={32}/><h1>Purchase approvals.<br/>A clear path to decision.</h1><p>Submit requests, review assignments and see each decision in one workspace.</p></div></section>
    <section className="login-main"><form className="login-form" onSubmit={async (event) => {
      event.preventDefault();
      const values = new FormData(event.currentTarget);
      try { await auth.mutateAsync({email: String(values.get('email')), password: String(values.get('password')), remember:values.has('remember')}); navigate(location.state?.from ?? '/', {replace:true}); } catch { /* Mutation error is shown below. */ }
    }}><h2>Sign in to FlowForge</h2><p>Use your workspace account to continue.</p>
      {(session.expired || location.pathname==='/session-expired') && <div className="feedback" role="status">Your session ended. Sign in again to continue.</div>}
      <ErrorMessage error={error}/>
      {error instanceof ApiError && error.problem.code==='ACCOUNT_PENDING' && <Link to="/pending-approval">View approval status</Link>}
      {location.state?.message && <p role="status">{location.state.message}</p>}
      {import.meta.env.VITE_DEMO_LOGIN === 'true' && <label>Demo account
        <select disabled={auth.isPending} value={email} onChange={event => {setEmail(event.target.value); auth.reset();}}>
          <option value="">Choose a role or enter an email</option>
          <option value="requester@example.invalid">Employee (requester)</option>
          <option value="manager@example.invalid">Manager</option>
          <option value="finance@example.invalid">Finance</option>
          <option value="senior@example.invalid">Senior management</option>
          <option value="workflow-admin@example.invalid">Workflow admin</option>
          <option value="auditor@example.invalid">Auditor</option>
        </select>
      </label>}
      <label>Email address<input type="email" name="email" autoComplete="username" value={email}
        onChange={event => setEmail(event.target.value)} required/></label>
      <div><label htmlFor="login-password">Password</label>
        <div className="login-password">
          <input id="login-password" type={visible ? 'text' : 'password'} name="password" autoComplete="current-password"
            onChange={event => setEdgeSpace(event.target.value.trim() !== event.target.value)} required/>
          <button type="button" className="button secondary" aria-label={visible ? 'Hide password' : 'Show password'}
            onClick={() => setVisible(!visible)}>{visible ? 'Hide' : 'Show'}</button>
        </div>
        {edgeSpace && <small role="status">Your password starts or ends with whitespace. Check for extra spaces from pasting.</small>}
      </div>
      <div className="auth-links"><label><input type="checkbox" name="remember"/> Remember me</label>
        {policy.data?.recovery && <Link to="/forgot-password">Forgot password?</Link>}</div>
      <button className="button" disabled={auth.isPending}>{auth.isPending?'Signing in...':'Sign in'} <ArrowRight size={17}/></button>
      <div className="auth-links">{policy.data?.enabled && <Link to="/register">Create account</Link>}
        {policy.data?.verification && policy.data.recovery && <Link to="/resend-verification">Resend verification</Link>}</div>
    </form></section></div>;
}
export function Forbidden() { return <><Heading title="Access restricted" subtitle="Your account does not have permission to open this page."/><Link className="button" to="/">Back to overview</Link></>; }
