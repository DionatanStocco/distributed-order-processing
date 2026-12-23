import { ChevronLeft, ChevronRight } from 'lucide-react'
import { Button } from './ui/button'
import { pageSize } from '../lib/api'

export function Pagination({ page, total, onChange }: { page: number; total: number; onChange: (page: number) => void }) {
  const pages = Math.max(1, Math.ceil(total / pageSize))
  return <div className="pagination">
    <span>{total} records · Page {page + 1} of {pages}</span>
    <div><Button variant="outline" size="sm" disabled={page === 0} onClick={() => onChange(page - 1)}>
      <ChevronLeft size={15} /> Previous</Button>
      <Button variant="outline" size="sm" disabled={page + 1 >= pages} onClick={() => onChange(page + 1)}>
        Next <ChevronRight size={15} /></Button></div>
  </div>
}
