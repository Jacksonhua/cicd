import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger' | 'muted'

const TONES: Record<Tone, string> = {
  neutral: 'border-rule-2 text-ink-2',
  info: 'border-signal text-signal',
  success: 'border-ok text-ok',
  warning: 'border-warn text-warn',
  danger: 'border-bad text-bad',
  muted: 'border-rule-2 text-ink-3',
}

export function Badge({
  tone = 'neutral',
  children,
  className,
}: {
  tone?: Tone
  children: ReactNode
  className?: string
}) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1 rounded-none border px-1.5 py-0.5 font-mono text-[9.5px] leading-4 tracking-[0.06em]',
        TONES[tone],
        className,
      )}
    >
      {children}
    </span>
  )
}
