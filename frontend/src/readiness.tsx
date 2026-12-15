import { Link } from 'react-router-dom';
import { useData } from './data';
import { useSession } from './session';
import { Badge, Empty, ErrorMessage, Heading, Loading, Metric } from './ui';

type Coverage={id:string;name:string;active:boolean;listed:boolean;members:number;pending:number;managers:number;available:string[];gaps:string[]};
export type ReadinessResult={departments:Coverage[];workflows:{id:string;name:string;status:string;gaps:string[]}[];
  unassigned:number;blocked:number;pending:number;incompleteApprovers:number;intakeOpen:boolean};

export function readiness(d:Coverage){
  if(!d.active)return 'INACTIVE';
  if(!d.available.length)return 'BLOCKED';
  if(!d.managers||d.gaps.length)return 'CONFIGURATION_REQUIRED';
  return d.listed?'READY':'WARNING';
}

export default function Readiness(){
  const {user}=useSession();
  const result=useData<ReadinessResult>('/admin/readiness',30000);
  const data=result.data;
  if(!data)return result.isPending?<Loading/>:<ErrorMessage error={result.error}/>;
  const missing=data.departments.filter(d=>d.active&&!d.managers);
  return <><Heading title="Organization readiness" subtitle="Check coverage before opening registration or publishing a new purchase route."
    action={<button className="button secondary" disabled={result.isFetching} onClick={()=>void result.refetch()}>Refresh checks</button>}/>
    <ErrorMessage error={result.error}/>
    <div className="metric-grid">
      <Metric label="Missing managers" value={missing.length} note="Active departments"/>
      <Metric label="No approved department" value={data.unassigned} note="Includes pending and service accounts"/>
      <Metric label="Awaiting review" value={data.pending}/>
      <Metric label="Blocked assignments" value={data.blocked}/>
    </div>
    <section className="panel"><h2>Identity and recovery</h2>
      <p>{data.incompleteApprovers} role holders are disabled, have an inactive department or lack the Approver role.</p>
      {!data.intakeOpen&&<p>Public registration is closed for this workspace.</p>}
      <div className="actions top"><Link to="/users?membership=UNASSIGNED">Unassigned users</Link>
        <Link to="/users?status=PENDING">Review registrations</Link>
        <Link to="/admin/departments">Manage departments and recover tasks</Link></div>
    </section>
    <section className="panel"><h2>Workflow checks</h2>
      <p>Missing Finance or Senior Management stages are warnings. Confirm whether your policy requires them.</p>
      {data.workflows.length?<ul className="plain-list">{data.workflows.map(w=><li key={w.id}>
        <strong>{w.name}</strong><Badge value={w.status!=='ACTIVE'?'CONFIGURATION_REQUIRED':w.gaps.length?'WARNING':'READY'}/>
        <p>{w.gaps.join(' · ')||'Shared stages covered. Check department coverage below.'}</p>
        {user?.roles.includes('WORKFLOW_ADMIN')?<Link to={'/workflows/'+w.id}>Review workflow</Link>:w.gaps.length>0&&<p>Ask a workflow administrator to review this policy.</p>}
      </li>)}</ul>:<Empty title="No current workflows"/>}
    </section>
    <section className="panel"><h2>Department coverage</h2>
      <p>Checks include conditional stages. A request can still require a different approver if the requester is the only candidate.</p>
      <div className="table-scroll"><table><thead><tr><th>Department</th><th>Readiness</th><th>Registration</th><th>Managers</th><th>Fully covered workflows</th><th>Missing coverage</th></tr></thead>
      <tbody>{data.departments.map(d=><tr key={d.id}>
        <td><Link to={'/users?departmentId='+d.id}>{d.name}</Link></td><td><Badge value={readiness(d)}/></td>
        <td>{d.listed?'Open':'Closed'}</td><td>{d.managers}</td>
        <td>{d.available.join(', ')||'—'}</td><td>{[...(!d.managers&&d.active?['Department manager']:[]),...d.gaps].join(' · ')||'—'}</td>
      </tr>)}</tbody></table></div>
    </section></>;
}
