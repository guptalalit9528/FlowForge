import { lazy, Suspense, useState, type FormEvent } from 'react';
import { Bell, Check, ChartNoAxesCombined } from 'lucide-react';
import { Link } from 'react-router-dom';
import { type FinancialResult, type Historical, type Notice, type Row, statuses } from './contracts';
import type {DepartmentOption} from './contracts';
import { queryString } from './api';
import { useData, useWrite } from './data';
import { useSession } from './session';
import { Badge, date, Empty, ErrorMessage, Heading, inr, label, Loading, Metric, number, Pager } from './ui';

const TrendChart = lazy(() => import('./report-charts').then(({ TrendChart }) => ({ default: TrendChart })));
const StatusChart = lazy(() => import('./report-charts').then(({ StatusChart }) => ({ default: StatusChart })));

export function Notifications() {
  const session=useSession();
  const [page,setPage]=useState(0);
  const [unread,setUnread]=useState(false);
  const notices=useData<Notice[]>('/notifications'+queryString({unread,page,size:20}),15000);
  const read=useWrite((id?:string) => session.request(id ? `/notifications/${id}/read` : '/notifications/read-all',
    {method:id ? 'PATCH' : 'POST'}));
  return <><Heading title="Notifications" subtitle="Approval activity and SLA alerts for your account."
    action={<button className="button secondary" disabled={read.isPending} onClick={() => read.mutate(undefined)}><Check size={17}/> Mark all as read</button>}/>
    <section className="panel"><div className="tabs"><button className={unread?'':'active'} onClick={() => {setUnread(false);setPage(0);}}>All notices</button>
      <button className={unread?'active':''} onClick={() => {setUnread(true);setPage(0);}}>Unread</button></div>
      <ErrorMessage error={notices.error ?? read.error}/>{read.isSuccess && <div className="toast" role="status">Notification status updated.</div>}
      {notices.isPending ? <Loading/> : notices.data?.length ? <ul className="plain-list">{notices.data.map((notice) =>
        <li className="notification-item" key={notice.id}><Bell size={18}/><div><strong>{notice.title}</strong><p>{notice.message}</p>
          <span>{date(notice.createdAt)}</span>{notice.requestId && <Link to={`/requests/${notice.requestId}`}>View purchase</Link>}</div>
          {!notice.readAt && <button className="button secondary" disabled={read.isPending} onClick={() => read.mutate(notice.id)}>Mark as read</button>}
        </li>)}</ul> : !notices.error && <Empty title="No notifications" text="Assignments and updates will appear here."/>}
      <Pager page={page} size={20} count={notices.data?.length ?? 0} change={setPage}/></section></>;
}
function Rows({rows,columns}: {rows?:Row[];columns:[string,string,((value: Row[string])=>string)?][]}) {
  if (!rows?.length) return <Empty title="No records in this view"/>;
  return <div className="table-scroll"><table><thead><tr>{columns.map(([field,title]) => <th key={field}>{title}</th>)}</tr></thead>
    <tbody>{rows.map((row,index) => <tr key={String(row.id ?? row.stageId ?? row.workflowVersionId ?? row.dataset ?? index)}>{columns.map(([field,,format]) =>
      <td key={field}>{row[field] === null || row[field] === undefined ? '—' : format ? format(row[field]) : String(row[field])}</td>)}</tr>)}</tbody></table></div>;
}
export function duration(value:Row[string]|undefined){
  if(value==null)return '\u2014';
  const seconds=Number(value);
  if(seconds>0&&seconds<0.01)return '< 0.01 s';
  if(seconds<60)return number(seconds)+' s';
  return seconds<3600?number(seconds/60)+' min':number(seconds/3600)+' h';
}
const percent=(value: Row[string] | undefined) => value === undefined || value === null ? '—' : `${number(Number(value))}%`;
const count=(value: Row[string] | undefined) => value == null ? '—' : number(Number(value),0);
const stageColumns: [string,string,((v:Row[string])=>string)?][]=[
  ['workflow','Workflow',v=>label(String(v))],['versionNumber','Version'],['stage','Stage'],['activatedTasks','Activated'],['completedTasks','Decided'],
  ['overdueTasks','Overdue'],['medianDecisionSeconds','Median',duration],['p95DecisionSeconds','P95',duration],['slaCompliancePercent','SLA compliance',percent],
];

function DurationBars({items}:{items:[string,number][]}){
  const measured=items.filter(([,v])=>Number.isFinite(v)&&v>=0);
  const max=Math.max(1,...measured.map(([,v])=>v));
  return <div className="coverage-bars">{measured.map(([name,value],i)=><label key={i}>
    {name} &middot; {duration(value)}
    <meter value={value} min={0} max={max}/></label>)}</div>;
}

export function Reports() {
  const {user}=useSession();
  const wide=user?.roles.some(r=>r==='AUDITOR'||r==='WORKFLOW_ADMIN');
  const departments=useData<DepartmentOption[]>(wide?'/departments/options?activeOnly=false':'');
  const [filters,setFilters]=useState<Record<string,string>>({});
  const history=useData<Row[]>('/reports/workflow-versions'+queryString({startDate:filters.startDate,endDate:filters.endDate}));
  const [tab,setTab]=useState('stages');
  const suffix=queryString(filters);
  const summary=useData<Row>('/reports/summary'+suffix);
  const durations=useData<Row>('/reports/approval-duration'+suffix);
  const trends=useData<Row[]>('/reports/request-trends'+suffix);
  const stages=useData<Row[]>(tab==='stages' ? '/reports/stage-performance'+suffix : tab==='bottlenecks' ? '/reports/bottlenecks'+suffix : '/reports/workflow-versions'+suffix);
  const chartData=summary.data && ['approved','rejected','inProgress','returnedForCorrection','drafts'].map((key) => ({
    name: label(key.replace(/[A-Z]/g,(char)=>`_${char}`)), requests: summary.data?.[key],
  }));
  return <><Heading title="Operational reports" subtitle="Purchase volumes, elapsed decision times and SLA outcomes in your access scope."/>
    <section className="panel"><form className="inline-form report-filters" onSubmit={(event) => {
      event.preventDefault(); setFilters(Object.fromEntries([...new FormData(event.currentTarget)].map(([key,value]) => [key,String(value)])));
    }}>
      <label>Start date (UTC)<input name="startDate" type="date"/></label><label>End date (exclusive)<input name="endDate" type="date"/></label>
      <label>Workflow<select name="workflow"><option value="">All workflows</option>
        {[...new Set([filters.workflow,...(history.data??[]).map(row=>String(row.workflow??''))].filter(Boolean))].map(code=><option key={code} value={code}>{label(code)}</option>)}</select></label>
      {wide && <label>Department<select name="departmentId"><option value="">All departments</option>
        {departments.data?.map(d=><option key={d.id} value={d.id}>{d.code} &mdash; {d.name}</option>)}
      </select></label>}
      <label>Status<select name="status"><option value="">All statuses</option>{statuses.map((status) => <option key={status} value={status}>{label(status)}</option>)}</select></label>
      <button className="button">Apply filters</button></form></section>
    {wide && <ErrorMessage error={departments.error}/>}
    {filters.departmentId && <section className="panel"><h2>Department at submission</h2>
      <p>{count(summary.data?.approved)} approved &middot; {count(summary.data?.rejected)} rejected &middot; {count(summary.data?.inProgress)} pending</p></section>}
    <ErrorMessage error={summary.error ?? durations.error ?? trends.error}/>
    <div className="metric-grid"><Metric label="Submitted requests" value={count(summary.data?.totalSubmitted)}/><Metric label="Approval rate" value={percent(summary.data?.approvalPercent)} note="Approved / terminal requests"/>
      <Metric label="Active tasks" value={count(summary.data?.activeTasks)} note={`${count(summary.data?.overdueTasks)} overdue`}/><Metric label="SLA compliance" value={percent(summary.data?.slaCompliancePercent)} note="Eligible decided or overdue tasks"/></div>
    <div className="columns"><section className="panel chart-panel"><h2>Request trends</h2>
      {trends.isPending ? <Loading/> : trends.data?.some((row) => Number(row.submitted)>0 || Number(row.completedOnDayInCohort)>0) ? <Suspense fallback={<Loading/>}><TrendChart data={trends.data}/></Suspense> : <Empty title="No requests in the selected period"/>}</section>
      <section className="panel chart-panel"><h2>Status distribution</h2>
       {chartData?.some((entry) => Number(entry.requests)>0) ? <Suspense fallback={<Loading/>}><StatusChart data={chartData}/></Suspense> : <Empty title="No status counts available"/>}</section></div>
    <section className="panel"><h2>Completed request lead time</h2><p>Calendar elapsed time from original submission to terminal decision. Open cases are counted separately.</p>
      <div className="metric-grid"><Metric label="Mean" value={duration(durations.data?.meanSeconds)}/><Metric label="Median" value={duration(durations.data?.medianSeconds)}/>
      <Metric label="P90" value={duration(durations.data?.p90Seconds)}/><Metric label="P95" value={duration(durations.data?.p95Seconds)}/></div>
      <DurationBars items={['meanSeconds','medianSeconds','p95Seconds'].map(k=>[label(k.replace('Seconds','')),Number(durations.data?.[k]??NaN)])}/>
      <p>{count(durations.data?.completedWithDuration)} completed with duration · {count(durations.data?.incompleteCount)} incomplete</p></section>
    <section className="panel"><div className="tabs">{[['stages','Stage performance'],['bottlenecks','Potential bottlenecks'],['versions','Workflow versions']].map(([key,name]) =>
      <button key={key} className={tab===key?'active':''} onClick={() => setTab(key)}>{name}</button>)}</div>
      {tab==='bottlenecks'&&<DurationBars items={(stages.data??[]).map(row=>[String(row.stage),Number(row.medianDecisionSeconds??NaN)])}/>}
      <ErrorMessage error={history.error??stages.error}/>{stages.isPending ? <Loading/> : <Rows rows={stages.data} columns={tab==='versions' ?
       [['workflow','Workflow',v=>label(String(v))],['versionNumber','Version'],['submitted','Submitted'],['approved','Approved'],['rejected','Rejected'],['medianSeconds','Median lead',duration]] : stageColumns}/>}</section>
  </>;
}

const evidence=['HISTORICAL_OBSERVATION','SYNTHETIC_BENCHMARK','CONTROLLED_MANUAL_EXPERIMENT','CONTROLLED_FLOWFORGE_EXPERIMENT','REAL_WORLD_PILOT_MEASUREMENT','ASSUMPTION','PROPOSED_TARGET'];
export function Evaluation() {
  const session=useSession();
  const [experiment,setExperiment]=useState('');
  const [classification,setClassification]=useState('CONTROLLED_MANUAL_EXPERIMENT');
  const [page,setPage]=useState(0);
  const baseline=useData<Historical>('/evaluation/historical-baselines');
  const observations=useData<Row[]>(experiment ? '/evaluation/measurements'+queryString({experimentId:experiment,evidenceClass:classification,page,size:20}) : '');
  const pairs=useData<Row[]>(experiment ? '/evaluation/comparison'+queryString({experimentId:experiment}) : '');
  const record=useWrite((body:Record<string,unknown>) => session.request('/evaluation/measurements',{method:'POST',body}));
  function capture(event:FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    const numeric=['approvalLevels','elapsedSeconds','activeHandlingMinutes','manualFollowups','dataEntryErrors','auditCompletenessPercent','userFeedbackRating'];
    const boolean=['slaCompliant','routingCorrect'];
    const body=Object.fromEntries([...fields].filter(([,value]) => value !== '').map(([name,value]) =>
      [name,numeric.includes(name) ? Number(value) : boolean.includes(name) ? value === 'true' : value]));
    record.mutate({...body,requestType:'PURCHASE'});
  }
  return <><Heading title="Research evidence" subtitle="Review historical context and source-referenced experiment observations."/>
    <section className="panel">
      <ErrorMessage error={baseline.error}/>{baseline.isPending ? <Loading/> : baseline.data && <>
        {baseline.data.evidenceClass === 'SYNTHETIC_BENCHMARK'
          ? <><h2>Synthetic datasets</h2><span className="badge">Synthetic benchmark</span></>
          : <><h2>Historical BPI datasets</h2><span className="badge">Historical observation</span></>}
        <p>{baseline.data.definition}</p>{baseline.data.limitations.map((text)=> <p key={text}>{text}</p>)}
        <Rows rows={baseline.data.datasets} columns={ [['dataset','Dataset'],['cases','Cases',count],['events','Events',count],['medianElapsedDays','Median days',count],['p90ElapsedDays','P90 days',(value)=>number(Number(value))],['p95ElapsedDays','P95 days',(value)=>number(Number(value))]] }/>
        <p>Source {baseline.data.sourceFile}</p></>}</section>
    <section className="panel"><h2>Experiment observations</h2><p>Operational purchase metrics are available in <Link to="/reports">Operational reports</Link>.</p>
      <form className="inline-form" onSubmit={(event) => {event.preventDefault();setExperiment(String(new FormData(event.currentTarget).get('experiment')).trim());setPage(0);}}>
        <label>Experiment identifier<input name="experiment" required pattern="[A-Za-z0-9._-]{1,80}"/></label><label>Evidence classification<select value={classification}
          onChange={(event)=>{setClassification(event.target.value);setPage(0);}}>{evidence.map((option)=><option key={option} value={option}>{label(option)}</option>)}</select></label>
        <button className="button">Find observations</button></form>
      <ErrorMessage error={observations.error ?? pairs.error}/>
      {experiment && <><Rows rows={observations.data} columns={ [['scenario_id','Scenario'],['evidence_class','Classification',(value)=>label(String(value))],['elapsed_seconds','Elapsed seconds'],['active_handling_minutes','Active handling minutes'],['source','Source']] }/>
        <Pager page={page} size={20} count={observations.data?.length ?? 0} change={setPage}/>
        <h3>Matched manual and FlowForge observations</h3><Rows rows={pairs.data} columns={ [['scenarioId','Scenario'],['matchedPairs','Pairs'],['meanElapsedDifferenceSeconds','Mean elapsed difference (s)'],['meanActiveDifferenceMinutes','Mean active difference (min)']] }/></>}
      {session.user?.roles.includes('WORKFLOW_ADMIN') && <details className="subsection"><summary>Record an observation</summary><form className="field-stack" onSubmit={capture}>
        <ErrorMessage error={record.error}/>{record.isSuccess && <div className="toast" role="status">Observation recorded.</div>}
        <div className="field-grid">{[['experimentId','Experiment ID',true],['scenarioId','Scenario ID',true],['pairKey','Pair key',false],['workflowVersionId','Published policy UUID',false],['source','Measurement source',true]].map(([name,title,required]) => <label key={String(name)}>{title}<input name={String(name)} required={Boolean(required)}/></label>)}
        <label>Evidence classification<select name="evidenceClass">{evidence.map((option)=><option key={option} value={option}>{label(option)}</option>)}</select></label>
        {[['approvalLevels','Approval levels',1],['elapsedSeconds','Elapsed seconds',0],['activeHandlingMinutes','Active handling minutes',0],['manualFollowups','Manual follow-ups',0],['dataEntryErrors','Data entry errors',0],['auditCompletenessPercent','Audit completeness (%)',0],['userFeedbackRating','Feedback (1–5)',1]].map(([name,title,min])=>
        <label key={name}>{title}<input name={String(name)} type="number" step="any" min={min} required={name==='approvalLevels'}/></label>)}
        {['routingCorrect','slaCompliant'].map((name) => <label key={name}>{name === 'routingCorrect' ? 'Routing correct' : 'SLA compliant'}<select name={name}><option value="">Unavailable</option><option value="true">Yes</option><option value="false">No</option></select></label>)}</div>
        <div><button className="button" disabled={record.isPending}>Record observation</button></div></form></details>}
    </section></>;
}
const financialFields=[
  ['monthlyRequests','Monthly requests'],['manualActiveMinutes','Manual active minutes per request'],['automatedActiveMinutes','FlowForge active minutes per request'],
  ['hourlyEmployeeCost','Hourly employee cost (INR)'],['monthlyOperatingCost','Monthly software cost (INR)'],['monthlyMaintenanceCost','Monthly maintenance (INR)'],
  ['implementationCost','Implementation cost (INR)'],['utilizationPercent','Recovered-time utilization (%)'],
];
const money=(value:number | null) => value === null ? '—' : inr(value);
export function Financial() {
  const session=useSession();
  const calculate=useWrite((body:Record<string,unknown>) => session.request<FinancialResult>('/evaluation/cost-benefit/calculate',{method:'POST',body}));
  function run(event:FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data=new FormData(event.currentTarget);
    const inputs=Object.fromEntries(financialFields.flatMap(([name]) => {
      const value=data.get(name);return value==='' || value===null ? [] : [[name,Number(value)]];
    }));
    calculate.mutate({currency:'INR',evidenceClass:'ASSUMPTION',scenario:data.get('scenario'),...inputs});
  }
  const result=calculate.data;
  return <><Heading title="Cost-benefit calculator" subtitle="Estimate INR productivity value using your own explicit assumptions."/>
    <section className="panel"><form className="field-stack" onSubmit={run}><h2>Hypothetical inputs</h2><ErrorMessage error={calculate.error}/>
      <div className="field-grid"><label>Scenario<select name="scenario"><option>MODERATE</option><option>CONSERVATIVE</option><option>OPTIMISTIC</option></select></label>
      {financialFields.map(([name,title]) => <label key={name}>{title}<input name={name} type="number" min="0" max={name==='utilizationPercent'?100:undefined}
        step={name==='monthlyRequests'?'1':name.includes('Minutes')||name==='utilizationPercent'?'any':'0.01'}/></label>)}</div>
      <div><button className="button" disabled={calculate.isPending}><ChartNoAxesCombined size={17}/> Calculate</button></div>
    </form></section>
    {result && <section className="panel"><h2>Estimated productivity value</h2><Badge value={result.evidenceClass}/>
      {result.missingInputs.length > 0 ? <p role="status">Missing inputs: {result.missingInputs.map((name)=>financialFields.find(([key])=>key===name)?.[1] ?? name).join(', ')}.</p> :
       <div className="metric-grid"><Metric label="Monthly hours recovered" value={number(result.monthlyHoursRecovered)}/>
        <Metric label="Gross monthly value" value={money(result.grossMonthlyProductivityValue)}/><Metric label="Net monthly value" value={money(result.netMonthlyProductivityValue)}/>
        <Metric label="First-year net value" value={money(result.firstYearNetProductivityValue)}/><Metric label="First-year ROI" value={result.roiStatus==='UNDEFINED_ZERO_TOTAL_COST'?'Undefined (zero cost)':percent(result.firstYearRoiPercent)}/>
        <Metric label="Payback" value={result.paybackStatus==='NOT_ACHIEVED'?'Not achieved':`${number(result.paybackMonths)} months`}/></div>}
       <ul className="limits">{result.limitations.map((text)=><li key={text}>{text}</li>)}</ul></section>}
  </>;
}
