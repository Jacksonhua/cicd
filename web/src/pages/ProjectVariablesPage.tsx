import { type FormEvent, useState } from 'react'
import { useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Field } from '../components/ui/Field'
import { Input } from '../components/ui/Input'
import { Spinner } from '../components/ui/Spinner'
import { PasteImportDialog } from '../components/variables/PasteImportDialog'
import { VariableTable } from '../components/variables/VariableTable'
import { useAsync } from '../hooks/useAsync'

export function ProjectVariablesPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(() => api.variables.list(projectId), [projectId])

  const [key, setKey] = useState('')
  const [value, setValue] = useState('')
  const [secret, setSecret] = useState(false)
  const [remark, setRemark] = useState('')
  const [importing, setImporting] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setActionError(null)
    try {
      await api.variables.upsert(projectId, {
        key: key.trim(),
        value,
        isSecret: secret,
        remark: remark.trim() || null,
      })
      setKey('')
      setValue('')
      setSecret(false)
      setRemark('')
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  const remove = async (target: string) => {
    if (!window.confirm(`删除变量 ${target}？`)) {
      return
    }
    try {
      await api.variables.remove(projectId, target)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  return (
    <div className="space-y-4">
      <Card
        title="变量表"
        description="一张表驱动 .env / properties / yml 三种输出；key 统一小写点号"
        actions={<Button onClick={() => setImporting(true)}>逐行粘贴导入</Button>}
      >
        <form className="grid gap-3 md:grid-cols-5" onSubmit={submit}>
          <Field label="key" htmlFor="var-key">
            <Input
              id="var-key"
              value={key}
              onChange={(event) => setKey(event.target.value)}
              placeholder="spring.datasource.password"
              required
            />
          </Field>
          <Field label="值" htmlFor="var-value" hint="可留空，等于输出 KEY=">
            <Input
              id="var-value"
              type={secret ? 'password' : 'text'}
              autoComplete="new-password"
              value={value}
              onChange={(event) => setValue(event.target.value)}
            />
          </Field>
          <Field label="备注" htmlFor="var-remark">
            <Input id="var-remark" value={remark} onChange={(event) => setRemark(event.target.value)} />
          </Field>
          <div className="flex items-end gap-2 pb-1">
            <label className="flex items-center gap-1.5 text-xs text-ink-2">
              <input
                type="checkbox"
                checked={secret}
                onChange={(event) => setSecret(event.target.checked)}
              />
              敏感
            </label>
          </div>
          <div className="flex items-end">
            <Button variant="primary" type="submit">
              保存变量
            </Button>
          </div>
        </form>

        {actionError ? <p className="mt-2 text-xs text-bad">{actionError}</p> : null}

        <div className="mt-4">
          {loading ? <Spinner /> : null}
          {error ? <p className="text-sm text-bad">{errorMessage(error)}</p> : null}
          {data && data.length === 0 ? (
            <EmptyState title="还没有变量" hint="可以逐条添加，也可以整段粘贴 .env" />
          ) : null}
          {data && data.length > 0 ? <VariableTable variables={data} onDelete={remove} /> : null}
        </div>
      </Card>

      <p className="text-[11px] text-ink-3">
        敏感变量的明文只在后端解密后写入部署目录的配置文件；预览、日志与快照里都是 <code>********</code>。
      </p>

      <PasteImportDialog
        projectId={projectId}
        open={importing}
        onClose={() => setImporting(false)}
        onImported={reload}
      />
    </div>
  )
}
