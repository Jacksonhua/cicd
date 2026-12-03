import { ExternalLink } from 'lucide-react'
import { useState } from 'react'
import { useOutletContext } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { Project, ProjectRequest } from '../api/types'
import { PreviewDrawer } from '../components/preview/PreviewDrawer'
import { SettingsForm } from '../components/settings/SettingsForm'
import { Button } from '../components/ui/Button'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'

export function ProjectSettingsPage() {
  const { project: initial } = useOutletContext<{ project: Project }>()
  const [project, setProject] = useState(initial)
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [saved, setSaved] = useState(false)
  const [previewOpen, setPreviewOpen] = useState(false)

  const credentials = useAsync(() => api.credentials.list(), [])
  const registries = useAsync(() => api.registries.list(), [])

  const submit = async (body: ProjectRequest) => {
    setSubmitting(true)
    setError(null)
    setSaved(false)
    try {
      const updated = await api.projects.update(project.id, body)
      setProject(updated)
      setSaved(true)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3 border border-rule bg-paper-2 px-4 py-2.5">
        <p className="font-mono text-[10px] text-ink-3">
          所有字段留空即「用约定」，数据库存 null；约定值以灰色 placeholder 显示。
        </p>
        <Button className="ml-auto" type="button" onClick={() => setPreviewOpen(true)}>
          <ExternalLink className="h-4 w-4" aria-hidden="true" />
          解析预览
        </Button>
      </div>

      {saved ? <p className="font-mono text-[11px] text-ok">已保存</p> : null}

      {credentials.loading || registries.loading ? (
        <Spinner />
      ) : (
        <SettingsForm
          project={project}
          credentials={credentials.data ?? []}
          registries={registries.data ?? []}
          submitting={submitting}
          error={error}
          onSubmit={submit}
        />
      )}

      <PreviewDrawer
        projectId={project.id}
        open={previewOpen}
        onClose={() => setPreviewOpen(false)}
      />
    </div>
  )
}
