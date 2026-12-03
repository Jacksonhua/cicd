import { Ban, RefreshCw, Rocket, RotateCcw } from 'lucide-react'
import { type ReactNode, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { BuildResponse, BuildStatus } from '../api/types'
import { LogPanel } from '../components/build/LogPanel'
import { StageTimeline } from '../components/build/StageTimeline'
import { StatusBadge } from '../components/build/StatusBadge'
import { Button } from '../components/ui/Button'
import { Spinner } from '../components/ui/Spinner'
import { type StreamPhase, useBuildStream } from '../hooks/useEventSource'
import { useAsync } from '../hooks/useAsync'
import { type LogState, applyLogEvent, emptyLog, isTerminal, upsertStage } from '../lib/build'
import { cn } from '../lib/cn'
import { formatDateTime, formatDuration } from '../lib/format'

interface Notice {
  text: string
  tone: 'ok' | 'bad'
}

function Chip({ children, emphasis }: { children: ReactNode; emphasis?: boolean }) {
  return (
    <span
      className={cn(
        'border px-2 py-1 font-mono text-[10px]',
        emphasis ? 'border-ink text-ink' : 'border-rule text-ink-2',
      )}
    >
      {children}
    </span>
  )
}

function Meta({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="flex min-w-0 gap-2 border-b border-rule-2 py-1">
      <dt className="w-16 shrink-0 font-mono text-[10px] text-ink-3">{label}</dt>
      <dd
        className={cn('min-w-0 flex-1 truncate text-[11px] text-ink-2', mono && 'font-mono')}
        title={value}
      >
        {value}
      </dd>
    </div>
  )
}

export function BuildDetailPage() {
  const params = useParams()
  const projectId = Number(params.projectId)
  // URL 里是项目内构建号（#N），不是数据库全局 id：/projects/2/builds/1 就是该项目的 #1
  const buildNo = Number(params.buildNo)
  const { data, loading, error, reload } = useAsync(
    () => api.builds.getByNo(projectId, buildNo),
    [projectId, buildNo],
  )

  const [build, setBuild] = useState<BuildResponse | null>(null)
  const [log, setLog] = useState<LogState>(emptyLog)
  const logRef = useRef<LogState>(emptyLog)
  const loadedFor = useRef<number | null>(null)
  const [phase, setPhase] = useState<StreamPhase>('idle')
  const [actionError, setActionError] = useState<string | null>(null)
  const [notice, setNotice] = useState<Notice | null>(null)
  const [busy, setBusy] = useState(false)

  // 构建详情接口按 (项目, 构建号) 解析，拿到全局 id 之后 SSE 与操作仍走 id
  const buildId = build?.id ?? 0

  // 切换构建时把上一次的状态清干净，避免详情页之间串数据。
  useEffect(() => {
    loadedFor.current = null
    logRef.current = emptyLog
    setLog(emptyLog)
    setBuild(null)
    setPhase('idle')
    setActionError(null)
    setNotice(null)
  }, [buildNo])

  useEffect(() => {
    if (!data) {
      return
    }
    setBuild(data)
    // 只在首次载入（或切换构建）时清空日志；
    // 终态后 reload() 拿 final 字段时不能把已经收到的日志抹掉
    if (loadedFor.current !== data.id) {
      loadedFor.current = data.id
      logRef.current = emptyLog
      setLog(emptyLog)
    }
  }, [data])

  // 终态构建也连一次：服务端会先补全历史日志与阶段，再发 status 后关闭，
  // 这样打开一条已完成的构建仍能看到完整日志。
  const active = build !== null

  useBuildStream(buildId, {
    active,
    getOffset: () => logRef.current.offset,
    onLog: (payload) => {
      const next = applyLogEvent(logRef.current, payload)
      logRef.current = next
      setLog(next)
    },
    onStage: (payload) => {
      setBuild((current) =>
        current ? { ...current, stages: upsertStage(current.stages ?? [], payload) } : current,
      )
    },
    onStatus: (payload) => {
      setBuild((current) =>
        current ? { ...current, status: payload.status as BuildStatus } : current,
      )
      // 终态后重新拉一次，拿到 finishedAt / durationMs / 最终阶段
      reload()
    },
    onPhase: setPhase,
  })

  const runAction = async (action: () => Promise<unknown>, successText: string) => {
    setBusy(true)
    setActionError(null)
    setNotice(null)
    try {
      await action()
      setNotice({ text: successText, tone: 'ok' })
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  const retag = async () => {
    setBusy(true)
    setActionError(null)
    setNotice(null)
    try {
      const result = await api.builds.retag(buildId)
      // 推 tag 是独立步骤：失败也要把服务端结果（含 FAILED）原样展示出来
      setNotice({
        text: `重推 tag ${result.tag}：${result.status}${result.message ? ` · ${result.message}` : ''}`,
        tone: result.status === 'SUCCESS' ? 'ok' : 'bad',
      })
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  const redeploy = async () => {
    setBusy(true)
    setActionError(null)
    setNotice(null)
    try {
      const record = await api.projects.redeploy(projectId, buildId)
      setNotice({
        text: `重新部署 build#${record.buildId}：${record.status}${record.message ? ` · ${record.message}` : ''}`,
        tone: record.status === 'SUCCESS' ? 'ok' : 'bad',
      })
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  if (loading && !build) {
    return <Spinner />
  }
  if (error && !build) {
    return <p className="font-mono text-[11px] text-bad">{errorMessage(error)}</p>
  }
  if (!build) {
    return null
  }

  return (
    <div className="space-y-5">
      <div>
        <div className="flex items-center gap-2.5 font-mono text-[9.5px] uppercase tracking-[0.2em] text-ink-3">
          <span>
            build / {build.projectSlug} / #{build.buildNo}
          </span>
          <span className="h-px flex-1 bg-rule" aria-hidden="true" />
        </div>

        <div className="mt-2 flex flex-wrap items-start gap-x-4 gap-y-3">
          <div className="min-w-0">
            <h1 className="font-display text-[34px] font-semibold leading-none tracking-[-0.015em]">
              构建 #{build.buildNo}{' '}
              <span className="font-normal text-ink-3">· {build.projectSlug}</span>
            </h1>

            <div className="mt-3 flex flex-wrap items-center gap-2">
              <StatusBadge status={build.status} />
              {build.tagName ? <Chip emphasis>tag {build.tagName}</Chip> : null}
              <Chip>branch {build.branch ?? '—'}</Chip>
              <Chip>commit {build.commitSha ? build.commitSha.slice(0, 8) : '—'}</Chip>
              <Chip>{build.imageRef ?? '无镜像'}</Chip>
            </div>

            <p className="mt-2 font-mono text-[10px] text-ink-3">
              {build.triggerType === 'WEBHOOK' ? 'Webhook 触发' : '手动触发'}
              {build.triggerBy ? ` · ${build.triggerBy}` : ''} · 耗时{' '}
              {formatDuration(build.durationMs)}
            </p>

            <Link
              to={`/projects/${projectId}/builds`}
              className="mt-2 inline-block font-mono text-[10px] text-ink-3 hover:text-ink"
            >
              ← 构建历史
            </Link>
          </div>

          <div className="ml-auto flex flex-wrap gap-2">
            <Button
              variant="secondary"
              onClick={retag}
              disabled={busy || !build.tagName}
            >
              <RotateCcw className="h-4 w-4" aria-hidden="true" />
              重推 tag
            </Button>
            <Button
              variant="danger"
              onClick={() => runAction(() => api.builds.cancel(buildId), '已请求取消构建')}
              disabled={busy || isTerminal(build.status)}
            >
              <Ban className="h-4 w-4" aria-hidden="true" />
              取消构建
            </Button>
            <Button onClick={redeploy} disabled={busy || !build.imageRef}>
              <Rocket className="h-4 w-4" aria-hidden="true" />
              重新部署
            </Button>
            <Button variant="ghost" onClick={reload} aria-label="刷新构建">
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
            </Button>
          </div>
        </div>
      </div>

      {actionError ? <p className="font-mono text-[11px] text-bad">{actionError}</p> : null}
      {notice ? (
        <p
          className={cn(
            'border-l-2 px-3 py-1.5 font-mono text-[11px]',
            notice.tone === 'ok'
              ? 'border-ok bg-ok/[0.05] text-ok'
              : 'border-bad bg-bad/[0.05] text-bad',
          )}
        >
          {notice.text}
        </p>
      ) : null}

      <dl className="grid grid-cols-2 gap-x-6 border-y border-rule py-2 md:grid-cols-4">
        <Meta label="分支" value={build.branch ?? '—'} mono />
        <Meta label="提交" value={build.commitSha ? build.commitSha.slice(0, 8) : '—'} mono />
        <Meta label="git tag" value={build.tagName ?? '—'} mono />
        <Meta label="镜像" value={build.imageRef ?? '—'} mono />
        <Meta label="pom 版本" value={build.pomVersion ?? '—'} mono />
        <Meta label="开始" value={formatDateTime(build.startedAt)} />
        <Meta label="结束" value={formatDateTime(build.finishedAt)} />
        <Meta label="错误阶段" value={build.errorStage ?? '—'} mono />
        {build.errorMessage ? (
          <div className="col-span-2 border-b border-rule-2 py-1 md:col-span-4">
            <dt className="font-mono text-[10px] text-ink-3">错误</dt>
            <dd className="mt-0.5 whitespace-pre-wrap break-all font-mono text-[11px] text-bad">
              {build.errorMessage}
            </dd>
          </div>
        ) : null}
      </dl>

      <div className="grid border border-ink bg-paper lg:h-[660px] lg:grid-cols-[304px_minmax(0,1fr)]">
        <div className="min-h-0 border-b border-ink lg:border-b-0 lg:border-r">
          <StageTimeline stages={build.stages ?? []} currentStage={build.currentStage} />
        </div>
        <div className="min-h-0">
          <LogPanel
            lines={log.lines}
            downloadUrl={api.builds.logUrl(buildId)}
            phase={phase}
            offset={log.offset}
            heightClass="h-[420px] lg:h-[598px]"
          />
        </div>
      </div>
    </div>
  )
}
