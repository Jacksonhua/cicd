import { useMemo, useState } from 'react'
import { errorMessage } from '../../api/client'
import { api } from '../../api/endpoints'
import { parsePaste } from '../../lib/parseVariables'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Textarea } from '../ui/Input'

export function PasteImportDialog({
  projectId,
  open,
  onClose,
  onImported,
}: {
  projectId: number
  open: boolean
  onClose: () => void
  onImported: () => void
}) {
  const [text, setText] = useState('')
  const [secret, setSecret] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const parsed = useMemo(() => parsePaste(text), [text])

  const importAll = async () => {
    setBusy(true)
    setError(null)
    try {
      // 串行提交：保证 upsert 顺序与粘贴顺序一致，失败时能精确定位到 key
      for (const row of parsed.rows) {
        await api.variables.upsert(projectId, { key: row.key, value: row.value, isSecret: secret })
      }
      setText('')
      onImported()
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
      title="逐行粘贴导入"
      onClose={onClose}
      widthClass="max-w-2xl"
      footer={
        <>
          <Button onClick={onClose}>取消</Button>
          <Button variant="primary" onClick={importAll} disabled={busy || parsed.rows.length === 0}>
            导入 {parsed.rows.length} 条
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        <p className="text-xs text-ink-3">
          每行一条 <code>key=value</code>，支持 <code>#</code> 注释与 <code>export</code> 前缀；key 必须是点号小写。
        </p>
        <Textarea
          rows={10}
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder={'spring.datasource.url=jdbc:mysql://db:3306/app\nspring.datasource.password=s3cret'}
        />
        <label className="flex items-center gap-2 text-xs text-ink-2">
          <input type="checkbox" checked={secret} onChange={(event) => setSecret(event.target.checked)} />
          全部标记为敏感（写入、预览、日志一律打码）
        </label>

        {parsed.errors.length > 0 ? (
          <ul className="space-y-1 rounded-none border border-warn bg-paper-2 p-2 text-[11px] text-warn">
            {parsed.errors.map((message) => (
              <li key={message}>{message}</li>
            ))}
          </ul>
        ) : null}

        {parsed.rows.length > 0 ? (
          <div className="max-h-40 overflow-auto rounded-none border border-rule">
            <table className="w-full text-left text-[11px]">
              <thead className="bg-paper-2 text-ink-3">
                <tr>
                  <th className="px-2 py-1 font-medium">key</th>
                  <th className="px-2 py-1 font-medium">值</th>
                </tr>
              </thead>
              <tbody className="text-ink-2">
                {parsed.rows.map((row) => (
                  <tr key={row.key} className="border-t border-rule">
                    <td className="px-2 py-1 font-mono">{row.key}</td>
                    <td className="px-2 py-1 font-mono">{secret ? '********' : row.value}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}

        {error ? <p className="text-xs text-bad">{error}</p> : null}
      </div>
    </Dialog>
  )
}
