import { useEffect, useRef } from 'react'
import { api } from '../api/endpoints'
import type { LogEventPayload, StageEventPayload, StatusEventPayload } from '../api/types'

export type StreamPhase = 'idle' | 'connecting' | 'open' | 'reconnecting' | 'closed'

interface BuildStreamOptions {
  active: boolean
  getOffset: () => number
  onLog: (payload: LogEventPayload) => void
  onStage: (payload: StageEventPayload) => void
  onStatus: (payload: StatusEventPayload) => void
  /** 可选：把连接阶段上报给状态栏，不影响数据流。 */
  onPhase?: (phase: StreamPhase) => void
}

const MAX_BACKOFF_MS = 15_000

// EventSource 自带的自动重连会复用建连时的 URL（offset 已过期），
// 因此这里在 onerror 里主动 close 并按最新 offset 重建连接。
export function useBuildStream(buildId: number, options: BuildStreamOptions): void {
  const callbacks = useRef(options)
  callbacks.current = options
  const { active } = options

  useEffect(() => {
    if (!active) {
      return
    }

    let disposed = false
    let attempt = 0
    let timer: number | undefined
    let source: EventSource | null = null

    const phase = (next: StreamPhase) => callbacks.current.onPhase?.(next)

    const connect = () => {
      if (disposed) {
        return
      }
      phase(attempt === 0 ? 'connecting' : 'reconnecting')
      source = new EventSource(api.builds.streamUrl(buildId, callbacks.current.getOffset()))

      source.onopen = () => {
        attempt = 0
        phase('open')
      }

      source.addEventListener('log', (event) => {
        callbacks.current.onLog(JSON.parse((event as MessageEvent).data) as LogEventPayload)
      })
      source.addEventListener('stage', (event) => {
        callbacks.current.onStage(JSON.parse((event as MessageEvent).data) as StageEventPayload)
      })
      source.addEventListener('status', (event) => {
        callbacks.current.onStatus(JSON.parse((event as MessageEvent).data) as StatusEventPayload)
        // 终态由服务端发出后关闭，这里不再重连
        disposed = true
        phase('closed')
        source?.close()
      })

      source.onerror = () => {
        if (disposed) {
          return
        }
        source?.close()
        attempt += 1
        phase('reconnecting')
        const delay = Math.min(1000 * 2 ** (attempt - 1), MAX_BACKOFF_MS)
        timer = window.setTimeout(connect, delay)
      }
    }

    connect()

    return () => {
      disposed = true
      if (timer !== undefined) {
        window.clearTimeout(timer)
      }
      source?.close()
    }
  }, [buildId, active])
}
