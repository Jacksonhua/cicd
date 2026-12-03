import { Plus } from 'lucide-react'
import { useState } from 'react'
import { useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { ConfigOutput } from '../api/types'
import { ConfigOutputDialog } from '../components/config/ConfigOutputDialog'
import { ConfigOutputTable } from '../components/config/ConfigOutputTable'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { groupByAnchor } from '../lib/grouping'

export function ProjectConfigOutputsPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(() => api.configOutputs.list(projectId), [projectId])
  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ConfigOutput | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const groups = groupByAnchor(data ?? [])

  const remove = async (output: ConfigOutput) => {
    if (!window.confirm(`删除配置输出 ${output.name}？`)) {
      return
    }
    try {
      await api.configOutputs.remove(projectId, output.id)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3">
        <p className="text-xs text-ink-3">
          一张变量表驱动全部输出；同一份内容既能生成 <code>.env</code>，也能生成 yml。
        </p>
        <Button
          variant="primary"
          className="ml-auto"
          onClick={() => {
            setEditing(null)
            setDialogOpen(true)
          }}
        >
          <Plus className="h-4 w-4" />
          新增输出
        </Button>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-bad">{errorMessage(error)}</p> : null}
      {actionError ? <p className="text-sm text-bad">{actionError}</p> : null}

      <Card
        title="DEPLOY 锚点"
        description="阶段 6 渲染到部署目录，改配置重启即可生效，不用重建镜像"
      >
        <ConfigOutputTable
          outputs={groups.DEPLOY}
          emptyHint="常见组合：.env（ENV）+ config/application-prod.yml（YML）"
          onEdit={(output) => {
            setEditing(output)
            setDialogOpen(true)
          }}
          onDelete={remove}
        />
      </Card>

      <Card
        title="BUILD 锚点"
        description="阶段 1 渲染进构建工作区，针对要烤进镜像的配置；不参与解析预览"
      >
        <ConfigOutputTable
          outputs={groups.BUILD}
          emptyHint="没有需要打进 jar 的配置就留空"
          onEdit={(output) => {
            setEditing(output)
            setDialogOpen(true)
          }}
          onDelete={remove}
        />
      </Card>

      <ConfigOutputDialog
        projectId={projectId}
        open={dialogOpen}
        editing={editing}
        onClose={() => setDialogOpen(false)}
        onSaved={reload}
      />
    </div>
  )
}
