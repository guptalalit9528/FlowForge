import { lazy } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { ApiError } from './api';
import { SessionProvider } from './session';
import { Guard, Overview, Shell } from './shell';
import { AccountPage } from './account-pages';
import { Forbidden, Login } from './auth-pages';
import { Heading } from './ui';
import './styles.css';

const Readiness = lazy(()=>import('./readiness'));
const Departments = lazy(()=>import('./departments'));
const Profile = lazy(() => import('./profile'));
const EditPurchase = lazy(() => import('./purchases').then(({ EditPurchase }) => ({ default: EditPurchase })));
const PurchaseDetail = lazy(() => import('./purchases').then(({ PurchaseDetail }) => ({ default: PurchaseDetail })));
const PurchaseForm = lazy(() => import('./purchases').then(({ PurchaseForm }) => ({ default: PurchaseForm })));
const Purchases = lazy(() => import('./purchases').then(({ Purchases }) => ({ default: Purchases })));
const TaskDetail = lazy(() => import('./purchases').then(({ TaskDetail }) => ({ default: TaskDetail })));
const Tasks = lazy(() => import('./purchases').then(({ Tasks }) => ({ default: Tasks })));
const WorkflowDetail = lazy(() => import('./admin').then(({ WorkflowDetail }) => ({ default: WorkflowDetail })));
const Workflows = lazy(() => import('./admin').then(({ Workflows }) => ({ default: Workflows })));
const UserDetail = lazy(() => import('./admin').then(({ UserDetail }) => ({ default: UserDetail })));
const Users = lazy(() => import('./admin').then(({ Users }) => ({ default: Users })));
const Evaluation = lazy(() => import('./reporting').then(({ Evaluation }) => ({ default: Evaluation })));
const Financial = lazy(() => import('./reporting').then(({ Financial }) => ({ default: Financial })));
const Notifications = lazy(() => import('./reporting').then(({ Notifications }) => ({ default: Notifications })));
const Reports = lazy(() => import('./reporting').then(({ Reports }) => ({ default: Reports })));

const query = new QueryClient({defaultOptions:{queries:{staleTime:3000, retry:(attempt,error) =>
  attempt < 1 && (!(error instanceof ApiError) || error.status >= 500)},mutations:{retry:false,gcTime:0}}});

createRoot(document.getElementById('root')!).render(
  <QueryClientProvider client={query}><SessionProvider><BrowserRouter><Routes>
    <Route path="/login" element={<Login/>}/>
    <Route path="/session-expired" element={<Login/>}/>
    {['register','verify-email','resend-verification','forgot-password','reset-password','pending-approval'].map(path=>
      <Route key={path} path={path} element={<AccountPage key={path}/>}/>)}
    <Route element={<Guard/>}><Route element={<Shell/>}>
      <Route index element={<Overview/>}/>
      <Route path="settings/change-password" element={<Profile/>}/><Route path="settings/profile" element={<Profile/>}/><Route path="profile" element={<Profile/>}/><Route path="notifications" element={<Notifications/>}/>
      <Route path="forbidden" element={<Forbidden/>}/>
      <Route element={<Guard roles={['REQUESTER','APPROVER','AUDITOR']}/>}>
        <Route path="requests" element={<Purchases/>}/><Route path="requests/:id" element={<PurchaseDetail/>}/>
      </Route>
      <Route element={<Guard roles={['REQUESTER']}/>}>
        <Route path="requests/new" element={<PurchaseForm/>}/><Route path="requests/:id/edit" element={<EditPurchase/>}/>
      </Route>
      <Route element={<Guard roles={['APPROVER']}/>}>
        <Route path="tasks" element={<Tasks/>}/><Route path="tasks/:id" element={<TaskDetail/>}/>
      </Route>
      <Route element={<Guard roles={['WORKFLOW_ADMIN','AUDITOR']}/>}>
        <Route path="workflows" element={<Workflows/>}/><Route path="workflows/:id" element={<WorkflowDetail/>}/>
        <Route path="evaluation" element={<Evaluation/>}/><Route path="financial" element={<Financial/>}/>
      </Route>
      <Route element={<Guard roles={['IDENTITY_ADMIN']}/>}>
        <Route path="admin/readiness" element={<Readiness/>}/><Route path="admin/departments" element={<Departments/>}/><Route path="users" element={<Users/>}/><Route path="users/:id" element={<UserDetail/>}/>
      </Route>
      <Route element={<Guard roles={['REQUESTER','APPROVER','WORKFLOW_ADMIN','AUDITOR']}/>}><Route path="reports" element={<Reports/>}/></Route>
      <Route path="*" element={<><Heading title="Page not found" subtitle="Check the workspace address."/><Link to="/">Back to overview</Link></>}/>
    </Route></Route>
  </Routes></BrowserRouter></SessionProvider></QueryClientProvider>,
);
