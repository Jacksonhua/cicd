import { Download, Search } from 'lucide-react'
import { useLayoutEffect, useRef, useState } from 'react'
import type { StreamPhase } from '../../hooks/useEventSource'
import { cn } from '../../lib/cn'

const RENDER_LIMIT = 5000

const TERM_OK = 'text-[#8FBF9A]'
const TERM_BAD = 'text-[#E0836F]'
const TERM_WARN = 'text-[#D7B26A]'
const TERM_DIM = 'text-[#8E8877]'
const TERM_HL = 'text-[#F2EFE6]'

const PHASE: Record<StreamPhase, { label: string; tone: string; live: boolean }> = {
  idle: { label: '待连接', tone: TERM_DIM, live: false },
  connecting: { label: '连接中', tone: TERM_WARN, live: true },
  open: { label: '实时', tone: TERM_OK, live: true },
  reconnecting: { label: '重连中', tone: TERM_WARN, live: true },
  closed: { label: '已结束', tone: TERM_DIM, live: false },
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

// 只是展示层着色：阶段前缀、$ 命令、成功/失败关键词。
// 日志内容本身（脱敏、阶段归属）完全由后端决定，这里不解析也不改写。
function splitPrefix(line: string): { prefix: string; body: string } {
  const matched = line.match(/^(\[[A-Z0-9_]+\]\s*)/)
  if (!matched) {
    return { prefix: '', body: line }
  }
  return { prefix: matched[1], body: line.slice(matched[1].length) }
}

function bodyTone(body: string): string {
  if (/^\$ /.test(body)) {
    return TERM_HL
  }
  if (/(✗|\bERROR\b|\bFAIL(?:ED|URE)?\b|exit [1-9]\d*)/i.test(body)) {
    return TERM_BAD
  }
  if (/(✓|\bSUCCESS\b|\bStarted\b)/i.test(body)) {
    return TERM_OK
  }
  if (/(warning|\bWARN\b|等待)/i.test(body)) {
    return TERM_WARN
  }
  return TERM_DIM
}

function highlight(text: string, query: string, tone: string) {
  if (!query) {
    return <span className={tone}>{text}</span>
  }
  const parts = text.split(new RegExp(`(${escapeRegExp(query)})`, 'ig'))
  const lowered = query.toLowerCase()
  return (
    <span className={tone}>
      {parts.map((part, index) =>
        part.toLowerCase() === lowered ? (
          <mark key={index} className="bg-signal/40 px-0.5 text-paper">
            {part}
          </mark>
        ) : (
          <span key={index}>{part}</span>
        ),
      )}
    </span>
  )
}

export function LogPanel({
  lines,
  downloadUrl,
  phase = 'idle',
  offset = 0,
  heightClass = 'h-[70vh]',
}: {
  lines: string[]
  downloadUrl: string
  phase?: StreamPhase
  offset?: number
  heightClass?: string
}) {
  const [query, setQuery] = useState('')
  const [follow, setFollow] = useState(true)
  const boxRef = useRef<HTMLDivElement>(null)

  const visible = lines.length > RENDER_LIMIT ? lines.slice(-RENDER_LIMIT) : lines
  const matches = query
    ? visible.filter((line) => line.toLowerCase().includes(query.toLowerCase())).length
    : 0
  const phaseInfo = PHASE[phase]

  useLayoutEffect(() => {
    const box = boxRef.current
    if (box && follow) {
      box.scrollTop = box.scrollHeight
    }
  }, [visible.length, follow])

  const onScroll = () => {
    const box = boxRef.current
    if (!box) {
      return
    }
    const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 24
    setFollow(atBottom)
  }

  return (
    <div className="flex min-h-0 flex-col border border-ink bg-term">
      <div className="flex h-8 shrink-0 items-center gap-2.5 border-b border-term-line px-3.5 font-mono text-[9.5px] tracking-[0.06em] text-[#8E8877]">
        <span className="text-term-ink">build.log</span>
        <span className={phaseInfo.live ? 'text-[#D9A06A]' : TERM_DIM}>
          ● {phaseInfo.label}
        </span>
        <Search className="ml-2 h-3.5 w-3.5 shrink-0 text-[#6E695B]" aria-hidden="true" />
        <input
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="搜索日志"
          aria-label="搜索日志"
          className="w-32 bg-transparent py-1 font-mono text-[10.5px] text-term-ink outline-none placeholder:text-[#6E695B] focus:w-48"
        />
        {query ? (
          <span className="shrink-0 text-[9px] text-[#6E695B]">{matches} 行命中</span>
        ) : null}
        <label className="ml-auto flex shrink-0 items-center gap-1.5 text-[9px] text-[#8E8877]">
          <input
            type="checkbox"
            checked={follow}
            onChange={(event) => setFollow(event.target.checked)}
            className="accent-signal"
          />
          自动跟随
        </label>
        <a
          href={downloadUrl}
          className="flex shrink-0 items-center gap-1 border border-term-line px-1.5 py-0.5 text-[9px] text-[#8E8877] hover:border-[#6E695B] hover:text-term-ink"
        >
          <Download className="h-3 w-3" aria-hidden="true" />
          下载
        </a>
      </div>

      <div
        ref={boxRef}
        onScroll={onScroll}
        data-testid="log-lines"
        className={cn(
          'min-h-0 flex-1 overflow-auto px-4 py-3 font-mono text-[12px] leading-[1.65] text-term-ink',
          heightClass,
        )}
      >
        {visible.length === 0 ? (
          <p className="text-[#6E695B]">等待日志…</p>
        ) : (
          visible.map((line, index) => {
            const { prefix, body } = splitPrefix(line)
            const tone = bodyTone(body)
            return (
              <div key={index} className="flex gap-2.5 whitespace-pre-wrap break-all">
                {prefix ? <span className="shrink-0 text-[#6E695B]">{prefix}</span> : null}
                {highlight(body, query, tone)}
              </div>
            )
          })
        )}
      </div>

      <div className="flex h-[28px] shrink-0 items-center gap-4 border-t border-term-line px-3.5 font-mono text-[9px] text-[#6E695B]">
        <span className={phaseInfo.tone}>● {phase === 'open' ? '实时' : phaseInfo.label}</span>
        <span>自动跟随 {follow ? '开' : '关'}</span>
        <span>SSE · offset {offset.toLocaleString('en-US')} · utf-8</span>
        <span className="ml-auto">
          {lines.length} 行
          {lines.length > RENDER_LIMIT ? ` · 仅渲染最近 ${RENDER_LIMIT} 行` : ''}
        </span>
      </div>
    </div>
  )
}
