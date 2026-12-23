import { AlertCircle, Inbox, LoaderCircle } from 'lucide-react'
import type { ReactNode } from 'react'
import { Button } from './button'

export function LoadingState({ children = 'Loading…' }: { children?: ReactNode }) {
  return <div className="state-message" role="status"><LoaderCircle className="animate-spin" size={18} />{children}</div>
}

export function EmptyState({ title, children }: { title: string; children: ReactNode }) {
  return <div className="empty-state"><span className="empty-icon"><Inbox size={23} /></span>
    <h2>{title}</h2><p>{children}</p></div>
}

export function ErrorState({ message, retry }: { message: string; retry?: () => void }) {
  return <div className="error-state" role="alert"><AlertCircle size={20} />
    <div><strong>Unable to load data</strong><p>{message}</p>
      {retry && <Button variant="outline" size="sm" onClick={retry}>Try again</Button>}</div></div>
}
