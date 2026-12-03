import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export function Field({
  label,
  htmlFor,
  hint,
  required,
  children,
  className,
}: {
  label: string
  htmlFor: string
  hint?: ReactNode
  required?: boolean
  children: ReactNode
  className?: string
}) {
  return (
    <div className={cn('min-w-0', className)}>
      <div className="mb-1 flex items-center gap-0.5">
        <label htmlFor={htmlFor} className="text-[11px] text-ink-2">
          {label}
        </label>
        {required ? (
          <span className="text-signal" aria-hidden="true">
            *
          </span>
        ) : null}
      </div>
      {children}
      {hint ? <p className="mt-1 font-mono text-[9.5px] leading-4 text-ink-3">{hint}</p> : null}
    </div>
  )
}
