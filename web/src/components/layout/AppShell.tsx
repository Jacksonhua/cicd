import { Boxes, Settings } from 'lucide-react'
import { NavLink, Outlet } from 'react-router-dom'
import { cn } from '../../lib/cn'

const navItem =
  'flex items-center gap-3 border-l-2 border-transparent px-5 py-[9px] text-[12.5px] text-ink-2 transition-colors hover:bg-paper-2 hover:text-ink'
const navItemActive = 'border-l-ink bg-paper-2 font-semibold text-ink'
const navIndex = 'w-3.5 font-mono text-[9.5px] tracking-[0.04em] text-ink-3'
const navIndexActive = 'text-signal'

export function AppShell() {
  return (
    <div className="flex h-full flex-col bg-paper font-sans text-[13px] leading-[1.5] text-ink">
      <header className="flex h-[60px] flex-none items-center gap-5 border-b border-ink bg-paper px-6">
        <div className="flex items-center gap-2.5">
          <span className="relative block h-[22px] w-[22px] bg-ink" aria-hidden="true">
            <span className="absolute inset-[5px] bg-paper" />
            <span className="absolute left-[9px] top-[9px] h-1 w-1 bg-signal" />
          </span>
          <span className="font-display text-[17px] font-semibold tracking-[0.22em]">CI/CD 控制台</span>
        </div>
        <span className="h-[26px] w-px bg-rule" aria-hidden="true" />
        <span className="font-mono text-[11px] tracking-[0.04em] text-ink-3">
          工作台 / <b className="font-medium text-ink">总览</b>
        </span>
        <div className="flex-1" />
        <span className="flex items-center gap-1.5 font-mono text-[10.5px] text-ink-3">
          <span aria-hidden="true">○</span>
          运行时未连接
        </span>
      </header>
      <div className="flex min-h-0 flex-1">
        <aside className="flex w-[212px] flex-none flex-col border-r border-rule">
          <div className="px-5 pb-2.5 pt-[18px] font-mono text-[9px] tracking-[0.18em] text-ink-3">
            导航
          </div>
          <nav className="flex flex-col">
            <NavLink
              to="/projects"
              className={({ isActive }) => cn(navItem, isActive && navItemActive)}
            >
              {({ isActive }) => (
                <>
                  <span aria-hidden="true" className={cn(navIndex, isActive && navIndexActive)}>
                    01
                  </span>
                  <Boxes className="h-4 w-4" aria-hidden="true" />
                  项目
                </>
              )}
            </NavLink>
            <NavLink
              to="/settings"
              className={({ isActive }) => cn(navItem, isActive && navItemActive)}
            >
              {({ isActive }) => (
                <>
                  <span aria-hidden="true" className={cn(navIndex, isActive && navIndexActive)}>
                    02
                  </span>
                  <Settings className="h-4 w-4" aria-hidden="true" />
                  全局设置
                </>
              )}
            </NavLink>
          </nav>
          <div className="flex-1" />
          <div className="border-t border-rule px-5 py-3 font-mono text-[9.5px] leading-[1.7] text-ink-3">
            <div className="flex justify-between gap-2">
              <span>构建区</span>
              <span className="text-ink-2">可删</span>
            </div>
            <div className="flex justify-between gap-2">
              <span>部署目录</span>
              <span className="text-signal">不可删</span>
            </div>
            <div className="mt-1.5">CICD_HOME ./data</div>
          </div>
        </aside>
        <main className="min-w-0 flex-1 overflow-auto px-[30px] py-6">
          <Outlet />
        </main>
      </div>
    </div>
  )
}
