import clsx from 'clsx'
import { ArrowLeft, ArrowRight, CheckCircle2, Loader2, RefreshCw, RotateCw, XCircle } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { conflictingDeploymentId, isNotFound } from '../api'
import type { Chunk, DeploymentDetail } from '../api/types'
import { ChunkGrid, TargetName, DeploymentStatusBadge } from '../components/domain'
import { Button, Card, CardHeader, CopyButton, EmptyState, ErrorState, Mono, Notice, ProgressBar, Skeleton } from '../components/ui'
import { useRetryDeployment, useSources, useTargets, useDeployment } from '../hooks/queries'
import { formatDateTime, formatDuration, formatTime, shortId } from '../lib/format'
import { chunkStatusLabel, isActiveDeployment } from '../lib/status'

export function DeploymentDetailPage() {
  const { deploymentId = '' } = useParams()
  const deployment = useDeployment(deploymentId)

  if (deployment.isPending) {
    return (
      <div className="space-y-6">
        <Skeleton className="h-8 w-1/2" />
        <Skeleton className="h-40" />
        <Skeleton className="h-32" />
      </div>
    )
  }
  if (deployment.isError) {
    return (
      <Card>
        {isNotFound(deployment.error) ? (
          <EmptyState
            title="배포를 찾을 수 없습니다"
            description={deploymentId}
            action={
              <Link to="/deployments">
                <Button variant="secondary">배포 이력으로</Button>
              </Link>
            }
          />
        ) : (
          <ErrorState error={deployment.error} onRetry={() => void deployment.refetch()} />
        )}
      </Card>
    )
  }
  return <Detail deployment={deployment.data} />
}

function Detail({ deployment: t }: { deployment: DeploymentDetail }) {
  const targets = useTargets()
  const sources = useSources()
  const retry = useRetryDeployment()
  const [selected, setSelected] = useState<number | null>(null)

  const active = isActiveDeployment(t.status)
  const failed = t.chunks.filter((c) => c.status === 'FAILED')
  const waiting = t.chunks.filter((c) => c.status === 'WAITING').length
  const skeletonApplied = t.chunks[0]?.status === 'APPLIED'
  const pending = t.progress.total - t.progress.succeeded - t.progress.failed
  const source = sources.data?.find((s) => s.sourceConfigId === t.sourceConfigId)
  const selectedChunk = selected === null ? null : t.chunks[selected]
  const redeployHref = `/deployments/new?source=${t.sourceConfigId}&curriculum=${encodeURIComponent(t.sourceId)}&target=${t.targetId}`

  return (
    <div className="space-y-6">
      <div>
        <Link to="/deployments" className="inline-flex items-center gap-1 text-sm text-slate-500 hover:text-slate-800">
          <ArrowLeft className="size-4" /> 배포 이력
        </Link>
        <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-2">
          <h1 className="text-2xl font-semibold tracking-tight">
            <Mono className="text-2xl">{t.sourceId}</Mono> <span className="font-medium text-slate-600">{t.sourceTitle}</span>
          </h1>
          <ArrowRight className="size-5 text-slate-400" />
          <TargetName targetId={t.targetId} targets={targets.data} className="text-lg font-medium" />
          <DeploymentStatusBadge status={t.status} />
        </div>
        <p className="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-slate-500">
          <span>
            요청 <span className="text-slate-700">{t.createdBy}</span> · {formatDateTime(t.createdAt)}
          </span>
          <span>원본 {source?.name ?? `#${t.sourceConfigId}`}</span>
          <span>걸린 시간 {active ? '진행 중' : formatDuration(t.createdAt, t.updatedAt)}</span>
          <span className="inline-flex items-center gap-1">
            배포 ID <Mono>{shortId(t.deploymentId)}</Mono>
            <CopyButton value={t.deploymentId} label="배포 ID 복사" />
          </span>
        </p>
      </div>

      {t.resultMessage && (
        <Notice tone={t.status === 'SUCCEEDED' ? 'success' : 'danger'} title={t.status === 'SUCCEEDED' ? '배포를 마쳤습니다' : '일부 청크가 반영되지 않았습니다'}>
          {t.resultMessage}
        </Notice>
      )}

      <Card>
        <CardHeader
          title="진행"
          description={
            <span className="tabular-nums">
              성공 {t.progress.succeeded} · 실패 {t.progress.failed} · 남음 {pending} / {t.progress.total}
            </span>
          }
          action={active && <Loader2 className="size-4 animate-spin text-sky-500" />}
        />
        <div className="space-y-4 p-5">
          <ProgressBar progress={t.progress} active={active} tone={active ? 'info' : 'success'} className="h-2" />
          <ChunkGrid chunks={t.chunks} selected={selected} onSelect={(o) => setSelected(selected === o ? null : o)} />
          <div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-slate-500">
            <Legend className="bg-emerald-500" label="성공" />
            <Legend className="bg-rose-500" label="실패" />
            <Legend className="bg-slate-200" label="대기" />
            <Legend className="bg-sky-300" label="응답 기다리는 중" />
            <Legend className="bg-sky-500" label="재전송 중(깜박임)" />
            <span>✕ 대상이 거절함 · ? 응답 없음</span>
            <span>테두리 칸(0번)은 뼈대(커리큘럼·학년·학기), 나머지는 과목 하나씩입니다. 칸을 누르면 내용이 보입니다.</span>
          </div>
          {selectedChunk && <ChunkInfo chunk={selectedChunk} />}
        </div>
      </Card>

      {t.status === 'FAILED' && (
        <Card>
          <CardHeader
            title={failed.length > 0 ? `실패한 청크 ${failed.length}개` : `보내지 못한 과목 ${waiting}개`}
            description={retryDescription(failed.length, waiting, skeletonApplied)}
            action={
              <Button onClick={() => retry.mutate(t.deploymentId)} disabled={retry.isPending}>
                {retry.isPending ? <Loader2 className="size-4 animate-spin" /> : <RotateCw className="size-4" />}
                재전송
              </Button>
            }
          />
          {retry.isError && (
            <Notice tone="danger" className="mx-5 mt-4">
              {retry.error.message}{' '}
              {conflictingDeploymentId(retry.error) && (
                <>
                  <Link to={`/deployments/${conflictingDeploymentId(retry.error)}`} className="font-medium underline">
                    최근 배포 보기
                  </Link>
                  {' · '}
                </>
              )}
              <Link to={redeployHref} className="font-medium underline">
                다시 배포하기
              </Link>
            </Notice>
          )}
          <ul className="divide-y divide-slate-100">
            {failed.map((c) => (
              <li key={c.chunkOffset} className="flex flex-wrap items-start gap-x-4 gap-y-1 px-5 py-3 text-sm">
                <Mono className="w-8 text-slate-400">#{c.chunkOffset}</Mono>
                <span className="w-56 font-medium text-slate-900">{c.label}</span>
                <span className="w-24 text-rose-700">{chunkStatusLabel(c)}</span>
                <span className="min-w-0 flex-1 text-rose-700">{failureText(c)}</span>
                <span className="text-xs text-slate-400">
                  {formatTime(c.processedAt)}
                  {c.retryCount > 0 && ` · 재전송 ${c.retryCount}회`}
                </span>
              </li>
            ))}
          </ul>
        </Card>
      )}

      <Card className="flex flex-wrap items-center justify-between gap-3 p-4">
        <p className="text-sm text-slate-600">
          {active ? (
            '배포가 끝나면 대상에 실제로 들어간 데이터를 원본과 비교할 수 있습니다.'
          ) : t.status === 'SUCCEEDED' ? (
            <span className="inline-flex items-center gap-1.5">
              <CheckCircle2 className="size-4 text-emerald-500" /> 대상에 원본과 똑같이 들어갔는지 확인해 보세요.
            </span>
          ) : (
            <span className="inline-flex items-center gap-1.5">
              <XCircle className="size-4 text-rose-500" /> 실패한 과목은 대상에 없거나 이전 내용으로 남아 있습니다.
            </span>
          )}
        </p>
        <div className="flex gap-2">
          {active ? (
            <Button variant="secondary" disabled>
              <RefreshCw className="size-4" />
              다시 배포
            </Button>
          ) : (
            <Link to={redeployHref}>
              <Button variant="secondary">
                <RefreshCw className="size-4" />
                다시 배포
              </Button>
            </Link>
          )}
          <Link to={`/targets/${t.targetId}/curriculums/${encodeURIComponent(t.sourceId)}`}>
            <Button variant="secondary">
              대상 데이터 확인 <ArrowRight className="size-4" />
            </Button>
          </Link>
        </div>
      </Card>
    </div>
  )
}

function Legend({ className, label }: { className: string; label: string }) {
  return (
    <span className="inline-flex items-center gap-1.5">
      <span className={clsx('size-2.5 rounded-[3px]', className)} />
      {label}
    </span>
  )
}

function ChunkInfo({ chunk }: { chunk: Chunk }) {
  const status = chunkStatusLabel(chunk)
  return (
    <div className="grid gap-x-6 gap-y-1 rounded-lg border border-slate-200 bg-slate-50 px-4 py-3 text-sm sm:grid-cols-[auto_1fr]">
      <span className="text-slate-500">청크</span>
      <span>
        <Mono>#{chunk.chunkOffset}</Mono> {chunk.label}
      </span>
      <span className="text-slate-500">상태</span>
      <span className={clsx(chunk.status === 'FAILED' && 'text-rose-700', chunk.status === 'APPLIED' && 'text-emerald-700')}>{status}</span>
      <span className="text-slate-500">처리 시각</span>
      <span>{formatTime(chunk.processedAt)}</span>
      {chunk.retryCount > 0 && (
        <>
          <span className="text-slate-500">재전송</span>
          <span>{chunk.retryCount}회</span>
        </>
      )}
      {chunk.status === 'FAILED' && (
        <>
          <span className="text-slate-500">실패 이유</span>
          <span className="text-rose-700">{failureText(chunk)}</span>
        </>
      )}
    </div>
  )
}

/**
 * 재전송하면 무엇이 나가는지 미리 알린다(docs/domain/retry.md 3장).
 * 뼈대가 실패했으면 원인을 하나로 말한다. 과목은 보내지 않았다(화면 설계 청크 표)
 */
function retryDescription(failed: number, waiting: number, skeletonApplied: boolean): string {
  if (!skeletonApplied) {
    return `뼈대가 실패해 과목 ${waiting}개를 보내지 않았습니다. 재전송하면 뼈대를 다시 보내고, 뼈대가 반영되면 과목이 이어서 나갑니다.`
  }
  const parts = []
  if (failed > 0) parts.push(`실패한 청크 ${failed}개`)
  if (waiting > 0) parts.push(`아직 보내지 않은 과목 ${waiting}개`)
  return `재전송하면 ${parts.join('와 ')}를 같은 내용으로 다시 보냅니다. 이미 반영된 것은 건드리지 않습니다.`
}

/** NO_REPLY 는 대상이 돌려준 말이 없다. 됐는지 모른다는 것을 알린다 */
function failureText(chunk: Chunk): string {
  if (chunk.failureKind === 'NO_REPLY') {
    return '기한 안에 응답이 없었습니다. 반영됐을 수도 있습니다. 늦게 성공 결과가 오면 스스로 반영됨으로 바뀝니다.'
  }
  return chunk.errorMessage ?? '대상이 사유를 보내지 않았습니다'
}
