import { Suspense, useState } from 'react';
import { Link, NavLink, Navigate, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { Activity, ArrowRight, Bell, ChartNoAxesCombined, ClipboardCheck, FileText, FlaskConical, GitBranch, LayoutDashboard, LogOut, Menu, Moon, Plus, Settings, ShieldCheck, Sun, Wallet, X } from 'lucide-react';
import { useData } from './data';
import { useSession } from './session';
import type { Notice, Role, Row } from './contracts';
import { ErrorMessage, Loading, Metric, number } from './ui';

const routes: {url: string; name: string; icon: typeof Activity; roles?: Role[]}[] = [
  {url: '/', name: 'Overview', icon: LayoutDashboard},
  {url:'/requests/new',name:'New request',icon:Plus,roles:['REQUESTER']},
  {url: '/requests', name: 'Purchase requests', icon: FileText, roles: ['REQUESTER','APPROVER','AUDITOR']},
  {url: '/tasks', name: 'Approval inbox', icon: ClipboardCheck, roles: ['APPROVER']},
  {url:'/tasks?history=true',name:'Decision history',icon:Activity,roles:['APPROVER']},
  {url: '/notifications', name: 'Notifications', icon: Bell},
  {url: '/workflows', name: 'Workflows', icon: GitBranch, roles: ['WORKFLOW_ADMIN','AUDITOR']},
  {url:'/admin/readiness',name:'Organization readiness',icon:Activity,roles:['IDENTITY_ADMIN']},
  {url:'/users?status=PENDING',name:'Membership approvals',icon:ClipboardCheck,roles:['IDENTITY_ADMIN']},
  {url:'/admin/departments',name:'Departments',icon:LayoutDashboard,roles:['IDENTITY_ADMIN']},
  {url: '/users', name: 'User administration', icon: ShieldCheck, roles: ['IDENTITY_ADMIN']},
  {url: '/reports', name: 'Operational reports', icon: ChartNoAxesCombined, roles: ['REQUESTER','APPROVER','WORKFLOW_ADMIN','AUDITOR']},
  {url: '/evaluation', name: 'Research evidence', icon: FlaskConical, roles: ['WORKFLOW_ADMIN','AUDITOR']},
  {url: '/financial', name: 'Cost-benefit calculator', icon: Wallet, roles: ['WORKFLOW_ADMIN','AUDITOR']},
];
export const allows = (actual: Role[], accepted?: Role[]) => !accepted || actual.some((role) => accepted.includes(role));
export function Guard({roles}: {roles?: Role[]}) {
  const {user,expired} = useSession();
  const location = useLocation();
  if (!user) return <Navigate to={expired?'/session-expired':'/login'} state={{from: location.pathname}} replace/>;
  if (!allows(user.roles, roles)) return <Navigate to="/forbidden" replace/>;
  return <Outlet/>;
}
export function Brand() {
  return <div className="brand"><span><Activity size={22}/></span><div>FlowForge<small>Procurement workspace</small></div></div>;
}
export function Shell() {
  const {user, logout} = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const [collapsed, setCollapsed] = useState(false);
  const [open, setOpen] = useState(false);
  const [dark, setDark] = useState(() => localStorage.getItem('flowforge-theme') === 'dark');
  const count = useData<{unread: number}>('/notifications/unread-count', 15000);
  const items = useData<Notice[]>('/notifications?size=4', 30000);
  const title = routes.find((route) => route.url !== '/' && location.pathname.startsWith(route.url))?.name ?? 'Workspace';
  function theme() { localStorage.setItem('flowforge-theme', dark ? 'light' : 'dark'); setDark(!dark); }
  const initials = user?.displayName.split(/\s+/).slice(0, 2).map((word) => word[0]).join('').toUpperCase();
  return <div className={`app ${dark ? 'dark' : ''} ${collapsed ? 'collapsed' : ''} ${open ? 'mobile-open' : ''}`}>
    <a className="skip-link" href="#content">Skip to content</a>
    {open && <button className="mobile-overlay" aria-label="Close navigation" onClick={() => setOpen(false)}/>}
    <aside className="sidebar" aria-label="Workspace navigation">
      <Brand/><button className="icon-button mobile-close" onClick={() => setOpen(false)} aria-label="Close navigation"><X size={20}/></button>
      <p className="nav-kicker">Workspace</p>
      <nav>{routes.filter(({roles}) => allows(user!.roles, roles)).map(({url,name,icon: Icon}) =>
        <NavLink to={url} key={url} className={({isActive})=>isActive && (url.includes('?')?location.search==='?'+url.split('?')[1]:!location.search.startsWith('?history=true')&&!location.search.startsWith('?status=PENDING'))?'active':''} end={url === '/'||url==='/requests'&&location.pathname==='/requests/new'} onClick={() => setOpen(false)} title={name}><Icon size={19}/><span>{name}</span></NavLink>)}
      </nav>
      <div className="side-bottom"><Link to="/profile" onClick={() => setOpen(false)}><span className="avatar">{initials}</span><div>{user?.displayName}<small>My profile</small></div></Link></div>
    </aside>
    <div className="workspace"><header className="topbar">
      <div className="crumb"><button className="icon-button desktop-menu" aria-label="Toggle sidebar" onClick={() => setCollapsed(!collapsed)}><Menu size={20}/></button>
        <button className="icon-button mobile-menu" aria-label="Open navigation" aria-expanded={open} onClick={() => setOpen(true)}><Menu size={20}/></button><span>{title}</span></div>
      <div className="top-actions">
        <button className="icon-button" aria-label={dark ? 'Use light theme' : 'Use dark theme'} onClick={theme}>{dark ? <Sun size={19}/> : <Moon size={19}/>}</button>
        <details className="alerts"><summary className="icon-button" aria-label={`Notifications, ${count.data?.unread ?? 0} unread`}><Bell size={20}/>{!!count.data?.unread && <b>{count.data.unread > 99 ? '99+' : count.data.unread}</b>}</summary>
          <div className="alert-menu"><h3>Notifications</h3>{items.data?.length ? items.data.map((notice) =>
            <Link key={notice.id} to={notice.requestId ? `/requests/${notice.requestId}` : '/notifications'} onClick={(event) => event.currentTarget.closest('details')?.removeAttribute('open')}>
              <span className={!notice.readAt ? 'unread-dot' : ''}/><span>{notice.title}</span></Link>) : <p>No notifications yet.</p>}
            <Link to="/notifications" onClick={(event) => event.currentTarget.closest('details')?.removeAttribute('open')}>Open notification center <ArrowRight size={15}/></Link>
          </div></details>
        <Link className="icon-button" to="/profile" aria-label="Profile settings"><Settings size={19}/></Link>
        <button className="icon-button" aria-label="Sign out" onClick={async () => {await logout().catch(() => {}); navigate('/login', {replace:true});}}><LogOut size={19}/></button>
      </div>
    </header><main id="content" tabIndex={-1}><Suspense fallback={<Loading/>}><Outlet/></Suspense></main></div>
  </div>;
}
export function Overview() {
  const {user} = useSession();
  const roles = user!.roles;
  const canReport = allows(roles, ['REQUESTER','APPROVER','WORKFLOW_ADMIN','AUDITOR']);
  const report = useData<Row>(canReport ? '/reports/summary' : '');
  const shortcuts = routes.filter(({url, roles: allowed}) => url !== '/' && allows(roles, allowed)).slice(0, 6);
  return <>
    <header className="welcome"><div><div className="welcome-label"><Activity size={16}/> Purchase operations</div>
      <h1>Welcome, {user!.displayName.split(' ')[0]}</h1><p>Manage purchases, see what needs attention, and track decisions across your workspace.</p></div>
      {roles.includes('REQUESTER') && <Link className="button" to="/requests/new"><Plus size={18}/> New purchase</Link>}</header>
    {canReport && <><div className="section-heading"><h2>Activity overview</h2><span>Latest 30 UTC days</span></div>
      <ErrorMessage error={report.error}/><div className="metric-grid">
        <Metric label="Submitted requests" value={number(report.data?.totalSubmitted as number,0)}/><Metric label="Active tasks" value={number(report.data?.activeTasks as number,0)}/>
        <Metric label="Overdue tasks" value={number(report.data?.overdueTasks as number,0)}/><Metric label="Approved requests" value={number(report.data?.approved as number,0)}/>
      </div></>}
    <div className="section-heading"><h2>Your workspace</h2></div>
    <div className="shortcut-grid">{shortcuts.map(({url,name,icon:Icon}) => <Link key={url} to={url} className="shortcut"><span><Icon size={22}/></span><strong>{name}</strong><ArrowRight size={17}/></Link>)}</div>
  </>;
}
