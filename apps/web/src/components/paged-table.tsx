import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { pageSize, type Page } from '../lib/api'
import { Pagination } from './pagination'
import { usePage } from '../hooks/use-page'
import { EmptyState, ErrorState, LoadingState } from './ui/states'

type Column<T> = { label: string; render: (item: T) => ReactNode }

export function PagedTable<T>({ title, queryKey, fetchPage, columns, rowKey }: {
  title: string
  queryKey: readonly unknown[]
  fetchPage: (page: number, size: number, signal?: AbortSignal) => Promise<Page<T>>
  columns: Column<T>[]
  rowKey: (item: T) => string
}) {
  const { page, setPage } = usePage()
  const query = useQuery({
    queryKey: [...queryKey, page, pageSize],
    queryFn: ({ signal }) => fetchPage(page, pageSize, signal),
  })
  return <section className="surface spaced">
    <h2 className="panel-title">{title}</h2>
    {query.isPending ? <LoadingState /> :
      query.isError ? <ErrorState message={query.error.message} retry={() => void query.refetch()} /> :
        <>
          {query.data.items.length === 0 ? <EmptyState title="No records found">
            {page > 0 ? 'Return to an earlier page to see records.' : 'Records will appear here when available.'}
          </EmptyState> :
            <div className="table-wrap"><table>
              <thead><tr>{columns.map(c => <th scope="col" key={c.label}>{c.label}</th>)}</tr></thead>
              <tbody>{query.data.items.map(item => <tr key={rowKey(item)}>
                {columns.map(c => <td key={c.label}>{c.render(item)}</td>)}
              </tr>)}</tbody>
            </table></div>}
          <Pagination page={page} total={query.data.total} onChange={setPage} />
        </>}
  </section>
}
