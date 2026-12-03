export function Spinner({ label = '加载中' }: { label?: string }) {
  return (
    <div className="flex items-center gap-2 py-4 font-mono text-[10.5px] text-ink-3">
      <span className="h-3 w-3 animate-spin rounded-full border-2 border-rule border-t-signal" />
      {label}
    </div>
  )
}
