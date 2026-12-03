import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export function Card({
  title,
  description,
  actions,
  children,
  className,
}: {
  title?: string
  description?: ReactNode
  actions?: ReactNode
  children: ReactNode
  className?: string
}) {
  return (
    <section className={cn('rounded-none border border-ink bg-paper', className)}>
      {title || actions ? (
        <header className="flex items-start gap-4 border-b border-rule px-4 py-3">
          <div className="min-w-0">
            {title ? (
              <h2 className="font-display text-[15px] font-semibold tracking-[-0.01em]">{title}</h2>
            ) : null}
            {description ? (
              <p className="mt-0.5 font-mono text-[9.5px] leading-4 text-ink-3">{description}</p>
            ) : null}
          </div>
          {actions ? <div className="ml-auto flex shrink-0 gap-2">{actions}</div> : null}
        </header>
      ) : null}
      <div className="p-4">{children}</div>
    </section>
  )
}
