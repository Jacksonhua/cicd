import { Pencil, Trash2 } from 'lucide-react'
import type { ConfigOutput } from '../../api/types'
import { Badge } from '../ui/Badge'
import { Button } from '../ui/Button'
import { EmptyState } from '../ui/EmptyState'

export function ConfigOutputTable({
  outputs,
  emptyHint,
  onEdit,
  onDelete,
}: {
  outputs: ConfigOutput[]
  emptyHint: string
  onEdit: (output: ConfigOutput) => void
  onDelete: (output: ConfigOutput) => void
}) {
  if (outputs.length === 0) {
    return <EmptyState title="没有配置输出" hint={emptyHint} />
  }
  return (
    <table className="w-full text-left text-xs">
      <thead className="text-ink-3">
        <tr>
          <th className="py-1.5 font-medium">名称</th>
          <th className="py-1.5 font-medium">格式</th>
          <th className="py-1.5 font-medium">落点</th>
          <th className="py-1.5 font-medium">排序</th>
          <th className="py-1.5 font-medium">状态</th>
          <th className="py-1.5" />
        </tr>
      </thead>
      <tbody className="text-ink-2">
        {outputs.map((output) => (
          <tr key={output.id} className="border-t border-rule">
            <td className="py-1.5 text-ink">{output.name}</td>
            <td className="py-1.5 font-mono text-[11px]">{output.format}</td>
            <td className="py-1.5 font-mono text-[11px] text-ink-3">{output.targetPath}</td>
            <td className="py-1.5 text-ink-3">{output.sort}</td>
            <td className="py-1.5">
              {output.enabled ? <Badge tone="success">启用</Badge> : <Badge tone="muted">停用</Badge>}
            </td>
            <td className="space-x-1 py-1.5 text-right">
              <Button variant="ghost" aria-label={`编辑 ${output.name}`} onClick={() => onEdit(output)}>
                <Pencil className="h-3.5 w-3.5" />
              </Button>
              <Button variant="ghost" aria-label={`删除 ${output.name}`} onClick={() => onDelete(output)}>
                <Trash2 className="h-3.5 w-3.5" />
              </Button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
