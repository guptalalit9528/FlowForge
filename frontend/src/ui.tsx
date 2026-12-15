import { useEffect, useRef, useState, type ReactNode } from 'react';
import { AlertCircle, ArrowLeft, ArrowRight, Inbox, X } from 'lucide-react';
import { ApiError } from './api';

export const label = (value: string) => value.toLowerCase().replaceAll('_', ' ').replace(/^./, (char) => char.toUpperCase());
export const inr = (amount: number) => new Intl.NumberFormat('en-IN', {style:'currency', currency:'INR'}).format(amount);
export const date = (value: string | null | undefined) => value ? new Intl.DateTimeFormat(undefined, {dateStyle:'medium',timeStyle:'short'}).format(new Date(value)) : '—';
export const number = (value?: number | string | null, digits = 2) => value === null || value === undefined ? '—' : new Intl.NumberFormat(undefined, {maximumFractionDigits: digits}).format(Number(value));
export function Badge({value}: {value: string}) { return <span className={`badge ${value.toLowerCase()}`}><i/>{label(value)}</span>; }
export function Heading({title, subtitle, action}: {title: string; subtitle: string; action?: ReactNode}) {
  return <header className="page-heading"><div><h1>{title}</h1><p>{subtitle}</p></div>{action}</header>;
}
export function ErrorMessage({error}: {error: unknown}) {
  if (!error) return null;
  const problem = error instanceof ApiError ? error.problem : undefined;
  return <div className="feedback error" role="alert"><AlertCircle size={18}/><div>{error instanceof Error ? error.message : 'Something went wrong.'}
    {problem?.correlationId && <small>Reference {problem.correlationId}</small>}</div></div>;
}
export function Empty({title, text}: {title: string; text?: string}) {
  return <div className="empty"><span><Inbox size={23}/></span><h3>{title}</h3>{text && <p>{text}</p>}</div>;
}
export function Loading() {
  return <div className="skeletons" role="status" aria-label="Loading"><i/><i/><i/></div>;
}
export function Pager({page, size, count, change, total}: {page: number; size: number; count: number; change: (page: number) => void; total?: number}) {
  if (page === 0 && count < size && (total === undefined || total <= size)) return null;
  return <div className="pager"><span>Page {page + 1}</span><button type="button" className="button secondary" disabled={page === 0} onClick={() => change(page - 1)}><ArrowLeft size={16}/> Previous</button>
    <button type="button" className="button secondary" disabled={total === undefined ? count < size : (page + 1) * size >= total} onClick={() => change(page + 1)}>Next <ArrowRight size={16}/></button></div>;
}
export function useConfirm() {
  const [prompt, setPrompt] = useState<{title: string; description: string; resolve: (accepted: boolean) => void} | null>(null);
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    if (prompt && !ref.current?.open) ref.current?.showModal();
    if (!prompt && ref.current?.open) ref.current.close();
  }, [prompt]);
  const settle = (accepted: boolean) => { prompt?.resolve(accepted); setPrompt(null); };
  return {
    ask: (title: string, description: string) => new Promise<boolean>((resolve) => setPrompt({title, description, resolve})),
    dialog: <dialog ref={ref} onCancel={(event) => {event.preventDefault(); settle(false);}} aria-label={prompt?.title}>
      <div className="dialog-head"><h2>{prompt?.title}</h2><button className="icon-button" aria-label="Close confirmation" onClick={() => settle(false)}><X size={20}/></button></div>
      <p>{prompt?.description}</p><div className="actions"><button className="button secondary" onClick={() => settle(false)}>Cancel</button>
        <button className="button" onClick={() => settle(true)}>Confirm</button></div>
    </dialog>,
  };
}
export function Metric({label: title, value, note}: {label: string; value: ReactNode; note?: string}) {
  return <article className="metric"><span>{title}</span><strong>{value}</strong>{note && <small>{note}</small>}</article>;
}
