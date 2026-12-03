import { Trash2 } from 'lucide-react'
import type { ProjectVariable } from '../../api/types'
import { Badge } from '../ui/Badge'
import { Button } from '../ui/Button'

export function VariableTable({
  variables,
  onDelete,
}: {
  variables: ProjectVariable[]
  onDelete: (key: string) => void
}) {
  return (
    <table className="w-full text-left text-xs">
      <thead className="text-ink-3">
        <tr>
          <th className="py-1.5 font-medium">key</th>
          <th className="py-1.5 font-medium">值</th>
          <th className="py-1.5 font-medium">敏感</th>
          <th className="py-1.5 font-medium">备注</th>
          <th className="py-1.5" />
        </tr>
      </thead>
      <tbody className="text-ink-2">
        {variables.map((variable) => (
          <tr key={variable.key} className="border-t border-rule">
            <td className="py-1.5 font-mono text-[11px] text-ink">{variable.key}</td>
            <td className="max-w-[320px] truncate py-1.5 font-mono text-[11px] text-ink-3">
              {variable.value ??
                (variable.isSecret ? (variable.hasValue ? '********' : '—') : '')}
            </td>
            <td className="py-1.5">{variable.isSecret ? <Badge tone="warning">敏感</Badge> : '—'}</td>
            <td className="py-1.5 text-ink-3">{variable.remark ?? '—'}</td>
            <td className="py-1.5 text-right">
              <Button
                variant="ghost"
                aria-label={`删除 ${variable.key}`}
                onClick={() => onDelete(variable.key)}
              >
                <Trash2 className="h-3.5 w-3.5" />
              </Button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
