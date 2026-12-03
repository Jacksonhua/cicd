import { type FormEvent, useState } from 'react'
import { api } from '../../api/endpoints'
import { errorMessage } from '../../api/client'
import type { Project } from '../../api/types'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Field } from '../ui/Field'
import { Input } from '../ui/Input'

export function NewProjectDialog({
  open,
  onClose,
  onCreated,
}: {
  open: boolean
  onClose: () => void
  onCreated: (project: Project) => void
}) {
  const [name, setName] = useState('')
  const [repoUrl, setRepoUrl] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const created = await api.projects.create({ name: name.trim(), repoUrl: repoUrl.trim() })
      setName('')
      setRepoUrl('')
      onCreated(created)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open={open}
      title="新建项目"
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose} type="button">
            取消
          </Button>
          <Button variant="primary" type="submit" form="new-project-form" disabled={busy}>
            创建
          </Button>
        </>
      }
    >
      <form id="new-project-form" className="space-y-4" onSubmit={submit}>
        <Field label="项目名称" htmlFor="new-name" required hint="slug 由名称自动生成，可重复时自动加后缀">
          <Input
            id="new-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="订单服务"
            required
            maxLength={100}
          />
        </Field>
        <Field label="仓库地址" htmlFor="new-repo" required>
          <Input
            id="new-repo"
            value={repoUrl}
            onChange={(event) => setRepoUrl(event.target.value)}
            placeholder="https://git.example.com/team/app.git"
            required
            maxLength={500}
          />
        </Field>
        {error ? <p className="font-mono text-[10.5px] text-bad">{error}</p> : null}
        <p className="font-mono text-[9.5px] leading-5 text-ink-3">
          其余字段全部留空即用约定，创建后可在「设置」里覆盖。
        </p>
      </form>
    </Dialog>
  )
}
