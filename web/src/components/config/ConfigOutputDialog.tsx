import { type FormEvent, useEffect, useState } from 'react'
import { errorMessage } from '../../api/client'
import { api } from '../../api/endpoints'
import type { ConfigAnchor, ConfigFormat, ConfigOutput, ConfigOutputRequest } from '../../api/types'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Field } from '../ui/Field'
import { Input, Select, Textarea } from '../ui/Input'

const EMPTY: ConfigOutputRequest = {
  name: '',
  format: 'ENV',
  anchor: 'DEPLOY',
  targetPath: '.env',
  template: null,
  enabled: true,
  sort: 0,
}

export function ConfigOutputDialog({
  projectId,
  open,
  editing,
  onClose,
  onSaved,
}: {
  projectId: number
  open: boolean
  editing: ConfigOutput | null
  onClose: () => void
  onSaved: () => void
}) {
  const [form, setForm] = useState<ConfigOutputRequest>(EMPTY)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open) {
      return
    }
    setForm(
      editing
        ? {
            name: editing.name,
            format: editing.format,
            anchor: editing.anchor,
            targetPath: editing.targetPath,
            template: editing.template,
            enabled: editing.enabled,
            sort: editing.sort,
          }
        : EMPTY,
    )
    setError(null)
  }, [open, editing])

  const set = (patch: Partial<ConfigOutputRequest>) => setForm((current) => ({ ...current, ...patch }))

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const body: ConfigOutputRequest = {
        ...form,
        name: form.name.trim(),
        targetPath: form.targetPath.trim(),
        template: form.format === 'CUSTOM' ? (form.template ?? '') : null,
      }
      if (editing) {
        await api.configOutputs.update(projectId, editing.id, body)
      } else {
        await api.configOutputs.create(projectId, body)
      }
      onSaved()
      onClose()
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open={open}
      title={editing ? '编辑配置输出' : '新增配置输出'}
      onClose={onClose}
      widthClass="max-w-2xl"
      footer={
        <>
          <Button onClick={onClose}>取消</Button>
          <Button variant="primary" type="submit" form="config-output-form" disabled={busy}>
            保存
          </Button>
        </>
      }
    >
      <form id="config-output-form" className="space-y-4" onSubmit={submit}>
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="名称" htmlFor="co-name" required>
            <Input
              id="co-name"
              value={form.name}
              onChange={(event) => set({ name: event.target.value })}
              placeholder="app-prod-yml"
              required
              maxLength={100}
            />
          </Field>
          <Field label="格式" htmlFor="co-format">
            <Select
              id="co-format"
              value={form.format}
              onChange={(event) => set({ format: event.target.value as ConfigFormat })}
            >
              <option value="ENV">ENV（.env）</option>
              <option value="PROPERTIES">PROPERTIES</option>
              <option value="YML">YML</option>
              <option value="CUSTOM">CUSTOM（自定义模板）</option>
            </Select>
          </Field>
          <Field label="生效时机" htmlFor="co-anchor" hint="DEPLOY 在阶段 6 渲染；BUILD 在阶段 1 渲染进工作区">
            <Select
              id="co-anchor"
              value={form.anchor}
              onChange={(event) => set({ anchor: event.target.value as ConfigAnchor })}
            >
              <option value="DEPLOY">DEPLOY（默认，落部署目录）</option>
              <option value="BUILD">BUILD（落构建工作区）</option>
            </Select>
          </Field>
          <Field label="落点路径" htmlFor="co-path" required hint="相对基准目录，不能含 ..">
            <Input
              id="co-path"
              value={form.targetPath}
              onChange={(event) => set({ targetPath: event.target.value })}
              placeholder="config/application-prod.yml"
              required
              maxLength={300}
            />
          </Field>
          <Field label="排序" htmlFor="co-sort">
            <Input
              id="co-sort"
              type="number"
              value={form.sort}
              onChange={(event) => set({ sort: Number(event.target.value) })}
            />
          </Field>
          <div className="flex items-end pb-1">
            <label className="flex items-center gap-1.5 text-xs text-ink-2">
              <input
                type="checkbox"
                checked={form.enabled}
                onChange={(event) => set({ enabled: event.target.checked })}
              />
              启用
            </label>
          </div>
          {form.format === 'CUSTOM' ? (
            <Field
              label="模板内容"
              htmlFor="co-template"
              className="md:col-span-2"
              hint="支持 {{key}} 占位符，引用未定义变量会渲染失败"
            >
              <Textarea
                id="co-template"
                rows={10}
                value={form.template ?? ''}
                onChange={(event) => set({ template: event.target.value })}
              />
            </Field>
          ) : null}
        </div>
        {error ? <p className="text-xs text-bad">{error}</p> : null}
      </form>
    </Dialog>
  )
}
