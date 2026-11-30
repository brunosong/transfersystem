import clsx from 'clsx'
import { Loader2 } from 'lucide-react'
import { useSearchParams } from 'react-router-dom'
import type { TargetTable } from '../api/types'
import { Card, CardHeader, EmptyState, EnvBadge, ErrorState, PageHeader, Skeleton, Table, Td, Th } from '../components/ui'
import { useTargetTables, useTargets } from '../hooks/queries'
import { sortTargets, systemLabel } from '../lib/targets'

/**
 * 대상 DB의 표를 그대로 보여 준다. 배포가 대상에 실제로 어떻게 들어갔는지 확인하는 로컬 전용 화면이다.
 * 고른 대상은 주소(?target=)에 남겨서 새로고침해도 그대로 본다
 */
export function TargetDbPage() {
  const targets = useTargets()
  const [params, setParams] = useSearchParams()
  const sorted = sortTargets(targets.data ?? [])
  const selected = sorted.find((t) => String(t.targetId) === params.get('target')) ?? sorted[0]
  const tables = useTargetTables(selected)

  return (
    <div className="space-y-6">
      <PageHeader title="대상 DB" description="대상에 실제로 들어간 데이터를 표 그대로 보여 줍니다. 5초마다 다시 읽습니다. 로컬에서만 볼 수 있습니다." />

      <div className="flex flex-wrap gap-2">
        {sorted.map((t) => (
          <button
            key={t.targetId}
            type="button"
            onClick={() => setParams({ target: String(t.targetId) })}
            className={clsx(
              'inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-sm',
              t.targetId === selected?.targetId ? 'border-brand-600 bg-brand-50 font-medium' : 'border-slate-200 bg-white hover:bg-slate-50',
            )}
          >
            {systemLabel(t.system)} <EnvBadge environment={t.environment} />
          </button>
        ))}
        {tables.isFetching && <Loader2 className="size-4 animate-spin self-center text-slate-400" />}
      </div>

      {targets.isError ? (
        <Card>
          <ErrorState error={targets.error} onRetry={() => void targets.refetch()} />
        </Card>
      ) : tables.isPending ? (
        <Skeleton className="h-40" />
      ) : tables.isError ? (
        <Card>
          <ErrorState error={tables.error} title="대상 DB를 읽지 못했습니다" onRetry={() => void tables.refetch()} />
        </Card>
      ) : tables.data.length === 0 ? (
        <Card>
          <EmptyState title="표가 없습니다" />
        </Card>
      ) : (
        tables.data.map((table) => <TableCard key={table.name} table={table} />)
      )}
    </div>
  )
}

function TableCard({ table }: { table: TargetTable }) {
  return (
    <Card>
      <CardHeader
        title={<span className="font-mono">{table.name}</span>}
        description={table.totalRows > table.rows.length ? `${table.totalRows}행 중 앞 ${table.rows.length}행` : `${table.totalRows}행`}
      />
      {table.rows.length === 0 ? (
        <p className="px-5 pb-5 text-sm text-slate-400">비어 있습니다</p>
      ) : (
          <Table>
            <thead>
              <tr>
                {table.columns.map((c) => (
                  <Th key={c} className="font-mono whitespace-nowrap">
                    {c}
                  </Th>
                ))}
              </tr>
            </thead>
            <tbody>
              {table.rows.map((row, i) => (
                <tr key={i}>
                  {row.map((value, j) => (
                    <Td key={j} className="font-mono text-xs whitespace-nowrap">
                      {value === null ? <span className="text-slate-300">NULL</span> : String(value)}
                    </Td>
                  ))}
                </tr>
              ))}
            </tbody>
          </Table>
      )}
    </Card>
  )
}
