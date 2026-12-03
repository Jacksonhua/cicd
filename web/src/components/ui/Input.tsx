import type { InputHTMLAttributes, SelectHTMLAttributes, TextareaHTMLAttributes } from 'react'
import { cn } from '../../lib/cn'

const BASE =
  'w-full rounded-none border border-rule bg-paper px-2.5 py-1.5 font-mono text-[11.5px] text-ink outline-none ' +
  'placeholder:text-ink-3 focus:border-ink disabled:opacity-60'

export function Input({ className, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return <input className={cn(BASE, className)} {...rest} />
}

export function Textarea({ className, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea className={cn(BASE, 'resize-y text-xs leading-5', className)} {...rest} />
}

export function Select({ className, ...rest }: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select className={cn(BASE, 'pr-8', className)} {...rest} />
}
