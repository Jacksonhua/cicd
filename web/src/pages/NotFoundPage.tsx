import { FileQuestion } from 'lucide-react'
import { Link } from 'react-router-dom'

export function NotFoundPage() {
  return (
    <section className="flex flex-col gap-3 py-20">
      <div className="font-mono text-[9.5px] tracking-[0.2em] text-ink-3">错误 404</div>
      <div className="flex items-center gap-3">
        <FileQuestion className="h-7 w-7 text-ink-3" aria-hidden="true" />
        <h1 className="font-display text-[38px] font-semibold leading-none tracking-[-0.015em]">
          页面不存在
        </h1>
      </div>
      <p className="text-ink-2">这个地址没有对应的页面。</p>
      <Link
        to="/projects"
        className="w-fit font-mono text-[10.5px] tracking-[0.06em] text-signal underline-offset-4 hover:underline"
      >
        返回项目列表
      </Link>
    </section>
  )
}
