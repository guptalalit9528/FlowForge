import { Area, AreaChart, Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import type { Row } from './contracts';

export function TrendChart({data}: {data: Row[]}) {
  return <ResponsiveContainer width="100%" height={255}><AreaChart data={data}>
        <CartesianGrid strokeDasharray="3 3" vertical={false}/><XAxis dataKey="day" minTickGap={28} tickFormatter={(value:string)=>value.slice(5,10)}/><YAxis allowDecimals={false}/>
        <Tooltip contentStyle={{backgroundColor:'var(--surface)',color:'var(--text)'}}/><Legend/><Area isAnimationActive={false} name="Submitted" dataKey="submitted" stroke="#285ee8" fill="#c6d8ff"/><Area isAnimationActive={false} name="Completed" dataKey="completedOnDayInCohort" stroke="#0a9876" fill="#bde8df"/>
      </AreaChart></ResponsiveContainer>;
}

export function StatusChart({data}: {data: {name: string; requests: Row[string] | undefined}[]}) {
  return <ResponsiveContainer width="100%" height={255}><BarChart data={data} layout="vertical" margin={{left:15}}>
        <CartesianGrid strokeDasharray="3 3" horizontal={false}/><XAxis type="number" allowDecimals={false}/><YAxis type="category" dataKey="name" width={105} tick={{fontSize:11}}/><Tooltip contentStyle={{backgroundColor:'var(--surface)',color:'var(--text)'}}/>
        <Bar isAnimationActive={false} dataKey="requests" name="Requests" fill="#285ee8" radius={[0,4,4,0]}/>
       </BarChart></ResponsiveContainer>;
}
