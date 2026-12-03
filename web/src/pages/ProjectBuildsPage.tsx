import { Play } from 'lucide-react'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { STAGE_LABEL } from '../api/types'
import { StatusBadge } from '../components/build/StatusBadge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { formatDateTime, formatDuration } from '../lib/format'

export function ProjectBuildsPage() {
  const projectId = Number(useParams().projectId)
  const navigate = useNavigate()
  const detailUrl = (buildNo: number) => `/projects/${projectId}/builds/${buildNo}`
  const { data, loading, error, reload } = useAsync(
    () => api.builds.list(projectId, 0, 50),
    [projectId],
  )
  const [actionError, setActionError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const trigger = async () => {
    setBusy(true)
    setActionError(null)
    try {
      await api.projects.startBuild(projectId)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card
      title="构建历史"
      description="最近 50 条 · 点击进入构建详情看阶段与实时日志"
      actions={
        <Button variant="primary" onClick={trigger} disabled={busy}>
          <Play className="h-4 w-4" aria-hidden="true" />
          触发构建
        </Button>
      }
    >
      {loading ? <Spinner /> : null}
      {error ? <p className="font-mono text-[11px] text-bad">{errorMessage(error)}</p> : null}
      {actionError ? <p className="font-mono text-[11px] text-bad">{actionError}</p> : null}

      {!loading && !error && data && data.content.length === 0 ? (
        <EmptyState title="还没有构建" hint="点右上角「触发构建」用当前分支跑第一次流水线" />
      ) : null}

      {data && data.content.length > 0 ? (
        <table className="w-full border-collapse text-left font-mono text-[11px]">
          <thead>
            <tr className="border-b border-ink text-[8.5px] uppercase tracking-[0.14em] text-ink-3">
              <th className="py-1.5 pr-3 font-medium">构建</th>
              <th className="py-1.5 pr-3 font-medium">状态</th>
              <th className="py-1.5 pr-3 font-medium">当前阶段</th>
              <th className="py-1.5 pr-3 font-medium">分支 / 提交</th>
              <th className="py-1.5 pr-3 font-medium">tag</th>
              <th className="py-1.5 pr-3 font-medium">耗时</th>
              <th className="py-1.5 pr-3 font-medium">开始</th>
              <th className="py-1.5 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            {data.content.map((build) => {
              const stage = build.errorStage ?? build.currentStage
              return (
                <tr
                  key={build.id}
                  className="cursor-pointer border-b border-rule-2 hover:bg-paper-2/50"
                  onClick={() => navigate(detailUrl(build.buildNo))}
                >
                  <td className="py-1.5 pr-3">
                    <Link
                      to={detailUrl(build.buildNo)}
                      className="text-signal hover:underline"
                      onClick={(event) => event.stopPropagation()}
                    >
                      #{build.buildNo}
                    </Link>
                  </td>
                  <td className="py-1.5 pr-3">
                    <StatusBadge status={build.status} />
                  </td>
                  <td className="py-1.5 pr-3 text-ink-2">
                    {stage ? STAGE_LABEL[stage] : '—'}
                  </td>
                  <td className="py-1.5 pr-3">
                    <span className="text-ink-2">{build.branch ?? '—'}</span>
                    <span className="ml-2 text-ink-3">{build.commitSubject ?? ''}</span>
                  </td>
                  <td className="py-1.5 pr-3 text-ink-3">{build.tagName ?? '—'}</td>
                  <td className="py-1.5 pr-3 text-ink-2">{formatDuration(build.durationMs)}</td>
                  <td className="py-1.5 pr-3 text-ink-3">{formatDateTime(build.startedAt)}</td>
                  <td className="py-1.5">
                    <Link
                      to={detailUrl(build.buildNo)}
                      className="text-ink-2 hover:text-ink hover:underline"
                      onClick={(event) => event.stopPropagation()}
                    >
                      查看日志
                    </Link>
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      ) : null}
    </Card>
  )
}
