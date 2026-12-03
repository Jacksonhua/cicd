export function ComingSoonPage({ title }: { title: string }) {
  return (
    <section className="max-w-3xl">
      <div className="flex items-center gap-2.5 font-mono text-[9.5px] tracking-[0.2em] text-ink-3">
        <span className="text-signal" aria-hidden="true">
          ●
        </span>
        <span>建设中</span>
        <span className="h-px flex-1 bg-rule" aria-hidden="true" />
      </div>
      <h1 className="mt-4 font-display text-[38px] font-semibold leading-none tracking-[-0.015em]">
        {title}
      </h1>
      <p className="mt-3 font-mono text-[10.5px] text-ink-3">该页面将在后续里程碑接入。</p>
    </section>
  )
}
