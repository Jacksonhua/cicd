import { Link } from 'react-router-dom'
import type { BuildResponse, BuildStatus, DeployRecordResponse, Project } from '../../api/types'
import { formatDateTime } from '../../lib/format'
import { cn } from '../../lib/cn'
import { StatusBadge } from '../build/StatusBadge'

// 左侧 3px 状态条：运行中 signal、成功 ok、失败 bad、中断 warn，其余用细线色。
const STATUS_BAR: Record<BuildStatus, string> = {
  QUEUED: 'border-l-rule',
  RUNNING: 'border-l-signal',
  SUCCESS: 'border-l-ok',
  FAILED: 'border-l-bad',
  CANCELLED: 'border-l-rule',
  INTERRUPTED: 'border-l-warn',
}

export function ProjectCard({
  project,
  latest,
  lastDeploy,
}: {
  project: Project
  latest: BuildResponse | null
  lastDeploy: DeployRecordResponse | null
}) {
  return (
    <Link
      to={`/projects/${project.id}/builds`}
      className={cn(
        'group flex flex-col gap-3 border border-l-[3px] border-ink bg-paper px-5 pb-3.5 pt-4 transition-colors hover:bg-paper-2',
        latest ? STATUS_BAR[latest.status] : 'border-l-rule',
      )}
    >
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h3 className="truncate font-display text-[21px] font-semibold leading-tight tracking-[-0.01em]">
            {project.name}
          </h3>
          <p className="mt-1 truncate font-mono text-[10px] text-ink-3">{project.slug}</p>
        </div>
        {latest ? <StatusBadge status={latest.status} /> : null}
      </div>

      {latest ? (
        <div className="flex items-center gap-2.5 border-t border-rule-2 pt-2.5 font-mono text-[10.5px] text-ink-2">
          <span className="text-ink-3">#{latest.buildNo}</span>
          <span className="truncate text-ink-3">{latest.currentStage ?? latest.branch ?? '—'}</span>
          <span className="ml-auto text-[10px] text-ink-3">{formatDateTime(latest.startedAt)}</span>
        </div>
      ) : (
        <div className="border-t border-rule-2 pt-2.5 font-mono text-[10.5px] text-ink-3">还没有构建</div>
      )}

      <div className="flex items-center justify-between gap-2 bg-paper-2 px-2 py-1.5 font-mono text-[10px]">
        <span className="shrink-0 text-ink-3">image</span>
        <span className="truncate text-ink-2">{latest?.tagName ?? '—'}</span>
      </div>

      <p className="truncate font-mono text-[10px] text-ink-3">
        {lastDeploy ? `最后部署 ${formatDateTime(lastDeploy.createdAt)}` : '未部署过'}
      </p>
    </Link>
  )
}
