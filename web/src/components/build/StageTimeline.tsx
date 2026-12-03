import {
  STAGE_LABEL,
  STAGE_ORDER,
  type StageResponse,
  type StageStatus,
  type StageType,
} from '../../api/types'
import { cn } from '../../lib/cn'
import { formatStageDuration } from '../../lib/format'
import { StatusBadge } from './StatusBadge'

const STATUS_BG: Record<StageStatus, string> = {
  PENDING: '',
  RUNNING: 'bg-signal/[0.07]',
  SUCCESS: 'bg-ok/[0.05]',
  FAILED: 'bg-bad/[0.06]',
  SKIPPED: '',
  WARNING: 'bg-warn/[0.06]',
  CANCELLED: '',
}

const PLACEHOLDER = (stage: StageType): StageResponse => ({
  stage,
  status: 'PENDING',
  exitCode: null,
  message: null,
  startedAt: null,
  finishedAt: null,
})

export function StageTimeline({
  stages,
  currentStage,
}: {
  stages: StageResponse[]
  currentStage?: StageType | null
}) {
  const byType = new Map<StageType, StageResponse>(stages.map((stage) => [stage.stage, stage]))

  return (
    <div
      data-testid="stage-timeline"
      className="flex h-full min-h-0 flex-col border border-ink bg-paper"
    >
      <div className="flex h-8 shrink-0 items-center border-b border-rule px-3.5 font-mono text-[9px] uppercase tracking-[0.14em] text-ink-3">
        7 阶段 / 顺序固定
      </div>

      <ol className="min-h-0 flex-1 overflow-auto">
        {STAGE_ORDER.map((type, index) => {
          const stage = byType.get(type) ?? PLACEHOLDER(type)
          const isCurrent = stage.stage === currentStage
          const hasMessage =
            Boolean(stage.message) && (stage.status === 'FAILED' || stage.status === 'WARNING')

          return (
            <li
              key={type}
              className={cn(
                'relative grid grid-cols-[22px_minmax(0,1fr)_auto] items-start gap-x-2.5 border-b border-rule-2 px-3.5 py-2.5',
                STATUS_BG[stage.status],
                isCurrent && 'border-l-2 border-l-signal',
              )}
            >
              <span className="pt-0.5 font-mono text-[9px] text-ink-3">
                {String(index + 1).padStart(2, '0')}
              </span>

              <div className="min-w-0">
                <div
                  className={cn(
                    'text-[12px] leading-[1.2] text-ink',
                    isCurrent && 'font-semibold',
                  )}
                >
                  {STAGE_LABEL[type]}
                </div>
                <div className="mt-1 font-mono text-[8.5px] uppercase tracking-[0.08em] text-ink-3">
                  {type}
                </div>
                <div className="mt-1.5 flex flex-wrap items-center gap-x-2 gap-y-1">
                  <StatusBadge status={stage.status} />
                  {stage.exitCode !== null ? (
                    <span className="font-mono text-[9px] text-ink-3">退出码 {stage.exitCode}</span>
                  ) : null}
                </div>

                {hasMessage ? (
                  <p
                    className={cn(
                      'mt-1 max-h-24 overflow-auto whitespace-pre-wrap break-all font-mono text-[10px] leading-4',
                      stage.status === 'FAILED' ? 'text-bad' : 'text-warn',
                    )}
                  >
                    {stage.message}
                  </p>
                ) : null}
              </div>

              <div className="pt-0.5 text-right font-mono text-[9.5px] text-ink-3">
                耗时 {formatStageDuration(stage.startedAt, stage.finishedAt)}
              </div>
            </li>
          )
        })}
      </ol>
    </div>
  )
}
