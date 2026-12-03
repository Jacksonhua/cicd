import { Rocket } from 'lucide-react'
import { useState } from 'react'
import { useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { Badge } from '../components/ui/Badge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { formatDateTime } from '../lib/format'

export function ProjectDeploysPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(
    () => api.projects.deploys(projectId),
    [projectId],
  )
  const [actionError, setActionError] = useState<string | null>(null)
  const [busyId, setBusyId] = useState<number | null>(null)

  const redeploy = async (buildId: number) => {
    setBusyId(buildId)
    setActionError(null)
    try {
      await api.projects.redeploy(projectId, buildId)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusyId(null)
    }
  }

  return (
    <Card
      title="部署记录"
      description="部署目录不会被构建清理；失败不自动回滚，可对历史构建重新部署"
    >
      {loading ? <Spinner /> : null}
      {error ? <p className="font-mono text-[11px] text-bad">{errorMessage(error)}</p> : null}
      {actionError ? <p className="font-mono text-[11px] text-bad">{actionError}</p> : null}
      {!loading && !error && data && data.length === 0 ? (
        <EmptyState title="还没有部署记录" hint="构建执行到阶段 6/7 后会在这里留下记录" />
      ) : null}

      {data && data.length > 0 ? (
        <table className="w-full border-collapse text-left font-mono text-[11px]">
          <thead>
            <tr className="border-b border-ink text-[8.5px] uppercase tracking-[0.14em] text-ink-3">
              <th className="py-1.5 pr-3 font-medium">时间</th>
              <th className="py-1.5 pr-3 font-medium">构建</th>
              <th className="py-1.5 pr-3 font-medium">镜像</th>
              <th className="py-1.5 pr-3 font-medium">状态</th>
              <th className="py-1.5 pr-3 font-medium">消息</th>
              <th className="py-1.5 font-medium">操作</th>
            </tr>
          </thead>
          <tbody>
            {data.map((record) => (
              <tr key={record.id} className="border-b border-rule-2">
                <td className="py-1.5 pr-3 text-ink-3">{formatDateTime(record.createdAt)}</td>
                <td className="py-1.5 pr-3 text-ink-2">build#{record.buildId}</td>
                <td className="max-w-[280px] truncate py-1.5 pr-3 text-ink-2">{record.imageRef}</td>
                <td className="py-1.5 pr-3">
                  <Badge
                    tone={
                      record.status === 'SUCCESS'
                        ? 'success'
                        : record.status === 'FAILED'
                          ? 'danger'
                          : 'warning'
                    }
                  >
                    {record.status}
                  </Badge>
                </td>
                <td className="max-w-[240px] truncate py-1.5 pr-3 text-ink-3">
                  {record.message ?? '—'}
                </td>
                <td className="py-1.5">
                  <Button
                    variant="ghost"
                    onClick={() => redeploy(record.buildId)}
                    disabled={busyId !== null}
                    aria-label={`重新部署 build#${record.buildId}`}
                    className="h-7 px-2"
                  >
                    <Rocket className="h-3.5 w-3.5" aria-hidden="true" />
                    {busyId === record.buildId ? '部署中…' : '重新部署'}
                  </Button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </Card>
  )
}
