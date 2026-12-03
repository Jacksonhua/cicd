import type { BuildStatus, StageStatus } from '../../api/types'
import { Badge, type Tone } from '../ui/Badge'

export type { Tone } from '../ui/Badge'

// 三重编码：符号 + 颜色 + 中文文字。符号单独成 aria-hidden 的 span，
// 避免与文字粘成一个节点，也方便读屏只读中文。
interface StatusEntry {
  symbol: string
  label: string
  tone: Tone
}

const BUILD: Record<BuildStatus, StatusEntry> = {
  QUEUED: { symbol: '○', label: '排队中', tone: 'muted' },
  RUNNING: { symbol: '●', label: '运行中', tone: 'info' },
  SUCCESS: { symbol: '●', label: '成功', tone: 'success' },
  FAILED: { symbol: '▲', label: '失败', tone: 'danger' },
  CANCELLED: { symbol: '–', label: '已取消', tone: 'neutral' },
  INTERRUPTED: { symbol: '▲', label: '已中断', tone: 'warning' },
}

const STAGE: Record<StageStatus, StatusEntry> = {
  PENDING: { symbol: '○', label: '待执行', tone: 'muted' },
  RUNNING: { symbol: '●', label: '运行中', tone: 'info' },
  SUCCESS: { symbol: '●', label: '成功', tone: 'success' },
  FAILED: { symbol: '▲', label: '失败', tone: 'danger' },
  SKIPPED: { symbol: '–', label: '已跳过', tone: 'neutral' },
  WARNING: { symbol: '▲', label: '告警', tone: 'warning' },
  CANCELLED: { symbol: '–', label: '已取消', tone: 'neutral' },
}

/** 表格里的紧凑形态：符号与文字同处一个文本节点，避免与徽章标签重复命中。 */
export const BUILD_STATUS_TEXT: Record<BuildStatus, string> = Object.fromEntries(
  Object.entries(BUILD).map(([key, entry]) => [key, `${entry.symbol} ${entry.label}`]),
) as Record<BuildStatus, string>

export function StatusBadge({ status }: { status: BuildStatus | StageStatus }) {
  const entry = (status in BUILD ? BUILD[status as BuildStatus] : STAGE[status as StageStatus]) ?? {
    symbol: '·',
    label: status,
    tone: 'neutral' as Tone,
  }
  return (
    <Badge tone={entry.tone}>
      <span aria-hidden="true">{entry.symbol}</span>
      <span>{entry.label}</span>
    </Badge>
  )
}
