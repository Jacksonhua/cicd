import type { ButtonHTMLAttributes } from 'react'
import { cn } from '../../lib/cn'

type Variant = 'primary' | 'secondary' | 'ghost' | 'danger'

const VARIANTS: Record<Variant, string> = {
  primary:
    'border border-ink bg-ink text-paper hover:border-signal hover:bg-signal disabled:border-ink-3 disabled:bg-ink-3',
  secondary: 'border border-ink bg-transparent text-ink hover:bg-paper-2',
  ghost: 'border border-transparent bg-transparent text-ink-2 hover:border-rule hover:text-ink',
  danger: 'border border-bad bg-transparent text-bad hover:bg-bad hover:text-paper',
}

export function Button({
  variant = 'secondary',
  className,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant }) {
  return (
    <button
      className={cn(
        'inline-flex h-[34px] items-center gap-2 rounded-none px-3.5 font-mono text-[10.5px] tracking-[0.06em] transition-colors disabled:cursor-not-allowed disabled:opacity-60',
        VARIANTS[variant],
        className,
      )}
      {...rest}
    />
  )
}
