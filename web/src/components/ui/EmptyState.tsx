import type { ReactNode } from 'react'

export function EmptyState({
  title,
  hint,
  action,
}: {
  title: string
  hint?: ReactNode
  action?: ReactNode
}) {
  return (
    <div className="flex flex-col items-center gap-2 border border-dashed border-rule px-4 py-10 text-center">
      <p className="text-[13px] text-ink-2">{title}</p>
      {hint ? <p className="font-mono text-[10px] leading-4 text-ink-3">{hint}</p> : null}
      {action}
    </div>
  )
}
