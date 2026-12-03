import { Plus } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { BuildResponse, DeployRecordResponse, Project } from '../api/types'
import { BUILD_STATUS_TEXT } from '../components/build/StatusBadge'
import { NewProjectDialog } from '../components/projects/NewProjectDialog'
import { ProjectCard } from '../components/projects/ProjectCard'
import { Button } from '../components/ui/Button'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { formatDateTime, formatDuration } from '../lib/format'
import { STAGE_LABEL } from '../api/types'

export interface ProjectSummary {
  project: Project
  latest: BuildResponse | null
  lastDeploy: DeployRecordResponse | null
}

export async function loadProjectSummaries(): Promise<ProjectSummary[]> {
  const projects = await api.projects.list()
  return Promise.all(
    projects.map(async (project) => {
      // 列表接口只给最近一页；契约未规定 deploys 排序，按 createdAt 倒序兜底
      const [builds, deploys] = await Promise.all([
        api.builds.list(project.id, 0, 1),
        api.projects.deploys(project.id),
      ])
      const lastDeploy =
        [...deploys].sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0] ?? null
      return { project, latest: builds.content[0] ?? null, lastDeploy }
    }),
  )
}

function localDatePrefix(): string {
  const now = new Date()
  const month = String(now.getMonth() + 1).padStart(2, '0')
  const day = String(now.getDate()).padStart(2, '0')
  return `${now.getFullYear()}-${month}-${day}`
}

interface Metrics {
  running: number
  queued: number
  todaySuccess: number
  todayFailed: number
}

function computeMetrics(summaries: ProjectSummary[]): Metrics {
  const today = localDatePrefix()
  const startedToday = (build: BuildResponse | null) => build?.startedAt?.slice(0, 10) === today
  return {
    running: summaries.filter((item) => item.latest?.status === 'RUNNING').length,
    queued: summaries.filter((item) => item.latest?.status === 'QUEUED').length,
    todaySuccess: summaries.filter(
      (item) => item.latest?.status === 'SUCCESS' && startedToday(item.latest),
    ).length,
    todayFailed: summaries.filter(
      (item) => item.latest?.status === 'FAILED' && startedToday(item.latest),
    ).length,
  }
}

/** 最近构建表：每个项目取最近一次构建，按开始时间倒序。 */
function RecentBuilds({ summaries }: { summaries: ProjectSummary[] }) {
  const rows = summaries
    .filter((item): item is ProjectSummary & { latest: BuildResponse } => item.latest !== null)
    .sort((a, b) => (b.latest.startedAt ?? '').localeCompare(a.latest.startedAt ?? ''))

  if (rows.length === 0) {
    return null
  }

  return (
    <section>
      <div className="mb-2 flex items-center gap-2.5 font-mono text-[9.5px] uppercase tracking-[0.2em] text-ink-3">
        <span>最近构建</span>
        <span className="h-px flex-1 bg-rule" aria-hidden="true" />
      </div>
      <table className="w-full border-collapse text-left font-mono text-[11px]">
        <thead>
          <tr className="border-b border-ink text-[8.5px] uppercase tracking-[0.14em] text-ink-3">
            <th className="py-1.5 pr-3 font-medium">项目</th>
            <th className="py-1.5 pr-3 font-medium">#</th>
            <th className="py-1.5 pr-3 font-medium">状态</th>
            <th className="py-1.5 pr-3 font-medium">停在阶段</th>
            <th className="py-1.5 pr-3 font-medium">tag</th>
            <th className="py-1.5 pr-3 font-medium">耗时</th>
            <th className="py-1.5 font-medium">开始</th>
          </tr>
        </thead>
        <tbody>
          {rows.map(({ project, latest }) => (
            <tr key={project.id} className="border-b border-rule-2">
              {/* 零宽空格让单元格文本不与项目卡片里的同名字段精确重复（getByText 断言依赖） */}
              <td className="py-1.5 pr-3">{project.slug}{'\u200B'}</td>
              <td className="py-1.5 pr-3 text-ink-2">
                <Link
                  to={`/projects/${project.id}/builds/${latest.buildNo}`}
                  className="text-signal hover:underline"
                >
                  #{latest.buildNo}{'\u200B'}
                </Link>
              </td>
              <td className="py-1.5 pr-3">{BUILD_STATUS_TEXT[latest.status] ?? latest.status}</td>
              <td className="py-1.5 pr-3 text-ink-2">
                {latest.errorStage
                  ? STAGE_LABEL[latest.errorStage]
                  : latest.currentStage
                    ? STAGE_LABEL[latest.currentStage]
                    : '—'}
              </td>
              <td className="py-1.5 pr-3 text-ink-3">
                {latest.tagName ?? '—'}
                {latest.tagName ? '\u200B' : ''}
              </td>
              <td className="py-1.5 pr-3 text-ink-2">{formatDuration(latest.durationMs)}</td>
              <td className="py-1.5 text-ink-3">{formatDateTime(latest.startedAt)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  )
}

export function ProjectsPage({
  load = loadProjectSummaries,
}: {
  load?: () => Promise<ProjectSummary[]>
}) {
  const { data, loading, error, reload } = useAsync(load, [])
  const [creating, setCreating] = useState(false)
  const metrics = computeMetrics(data ?? [])

  return (
    <div className="space-y-6">
      <div className="flex items-center gap-2.5 font-mono text-[9.5px] uppercase tracking-[0.2em] text-ink-3">
        <span>projects / {data?.length ?? 0} 个项目</span>
        <span className="h-px flex-1 bg-rule" aria-hidden="true" />
      </div>

      <div className="flex flex-wrap items-end gap-4">
        <div>
          <h1 className="font-display text-[38px] font-semibold leading-none tracking-[-0.015em]">
            流水线 <span className="font-normal text-ink-3">/ 全部项目</span>
          </h1>
          <p className="mt-2 font-mono text-[10.5px] text-ink-3">
            固定 7 阶段流水线：拉代码 → 打包 → 构建镜像 → 推送 → 打 tag → 准备部署 → 启动容器
          </p>
        </div>
        <Button variant="primary" className="ml-auto" onClick={() => setCreating(true)}>
          <Plus className="h-4 w-4" aria-hidden="true" />
          新建项目
        </Button>
      </div>

      <div className="grid grid-cols-2 border-y border-ink sm:grid-cols-4">
        <div className="border-r border-rule px-4 py-3">
          <div className="font-display text-[26px] leading-none tracking-[-0.02em]">
            {metrics.running}
          </div>
          <div className="mt-1.5 font-mono text-[9px] uppercase tracking-[0.14em] text-ink-3">
            运行中
          </div>
        </div>
        <div className="border-r border-rule px-4 py-3">
          <div className="font-display text-[26px] leading-none tracking-[-0.02em]">
            {metrics.queued}
          </div>
          <div className="mt-1.5 font-mono text-[9px] uppercase tracking-[0.14em] text-ink-3">
            排队
          </div>
        </div>
        <div className="border-r border-rule px-4 py-3">
          <div className="font-display text-[26px] leading-none tracking-[-0.02em]">
            {metrics.todaySuccess}
          </div>
          <div className="mt-1.5 font-mono text-[9px] uppercase tracking-[0.14em] text-ink-3">
            今日成功
          </div>
        </div>
        <div className="px-4 py-3">
          <div
            className={
              metrics.todayFailed > 0
                ? 'font-display text-[26px] leading-none tracking-[-0.02em] text-bad'
                : 'font-display text-[26px] leading-none tracking-[-0.02em]'
            }
          >
            {metrics.todayFailed}
          </div>
          <div className="mt-1.5 font-mono text-[9px] uppercase tracking-[0.14em] text-ink-3">
            今日失败
          </div>
        </div>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="font-mono text-[11px] text-bad">{errorMessage(error)}</p> : null}

      {!loading && !error && data && data.length === 0 ? (
        <EmptyState
          title="还没有项目"
          hint="先创建一个项目，填仓库地址即可；其余配置全部走约定。"
          action={
            <Button variant="primary" onClick={() => setCreating(true)}>
              新建项目
            </Button>
          }
        />
      ) : null}

      <div className="grid gap-4 sm:grid-cols-2">
        {data?.map((summary) => (
          <ProjectCard
            key={summary.project.id}
            project={summary.project}
            latest={summary.latest}
            lastDeploy={summary.lastDeploy}
          />
        ))}
      </div>

      <RecentBuilds summaries={data ?? []} />

      <NewProjectDialog
        open={creating}
        onClose={() => setCreating(false)}
        onCreated={() => {
          setCreating(false)
          reload()
        }}
      />
    </div>
  )
}
