import { NavLink, Outlet, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { cn } from '../lib/cn'

const TABS = [
  { to: 'settings', label: '设置' },
  { to: 'variables', label: '变量' },
  { to: 'config-outputs', label: '配置输出' },
  { to: 'builds', label: '构建' },
  { to: 'deploys', label: '部署' },
]

export function ProjectLayout() {
  const { projectId } = useParams()
  const id = Number(projectId)
  const { data: project, loading, error } = useAsync(() => api.projects.get(id), [id])

  return (
    <div className="space-y-6">
      <div>
        <div className="flex items-center gap-2.5 font-mono text-[9.5px] uppercase tracking-[0.2em] text-ink-3">
          <span>project / {project?.slug ?? '—'}</span>
          <span className="h-px flex-1 bg-rule" aria-hidden="true" />
        </div>
        <h1 className="mt-2 font-display text-[38px] font-semibold leading-none tracking-[-0.015em]">
          {project?.name ?? (loading ? '加载中…' : '项目')}
        </h1>
        <p className="mt-2 font-mono text-[10.5px] text-ink-3">
          <span className="text-ink-2">{project?.slug ?? ''}</span>
          {project?.repoUrl ? <span> · {project.repoUrl}</span> : null}
        </p>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="font-mono text-[11px] text-bad">{errorMessage(error)}</p> : null}

      <nav className="flex gap-1 border-b border-ink">
        {TABS.map((tab) => (
          <NavLink
            key={tab.to}
            to={tab.to}
            className={({ isActive }) =>
              cn(
                '-mb-px border-b-2 px-3 py-2 font-mono text-[11px] transition-colors',
                isActive
                  ? 'border-signal text-ink'
                  : 'border-transparent text-ink-3 hover:text-ink',
              )
            }
          >
            {tab.label}
          </NavLink>
        ))}
      </nav>

      {project ? <Outlet context={{ project }} /> : null}
    </div>
  )
}
