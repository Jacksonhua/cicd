import { act, render, screen } from '@testing-library/react'
import { useRef, useState } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { FakeEventSource, installFakeEventSource } from '../test/fakeEventSource'
import { useBuildStream } from './useEventSource'

function Probe({ active = true }: { active?: boolean }) {
  const offset = useRef(0)
  const [count, setCount] = useState(0)
  useBuildStream(11, {
    active,
    getOffset: () => offset.current,
    onLog: (payload) => {
      offset.current = payload.offset
      setCount((current) => current + payload.lines.length)
    },
    onStage: () => {},
    onStatus: () => {},
  })
  return <span data-testid="count">{count}</span>
}

describe('useBuildStream', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    installFakeEventSource()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('首次连接 offset=0，收到 log 事件追加行', () => {
    render(<Probe />)
    const source = FakeEventSource.latest()
    expect(source.url).toBe('/api/builds/11/stream?offset=0')

    act(() => source.emit('log', { offset: 42, lines: ['a', 'b'] }))
    expect(screen.getByTestId('count')).toHaveTextContent('2')
  })

  it('断线后按退避重连，并用最新 offset 续传', () => {
    render(<Probe />)
    const first = FakeEventSource.latest()
    act(() => first.emit('log', { offset: 42, lines: ['a'] }))

    act(() => first.fail())
    act(() => {
      vi.advanceTimersByTime(1000)
    })

    const second = FakeEventSource.latest()
    expect(second).not.toBe(first)
    expect(second.url).toBe('/api/builds/11/stream?offset=42')
  })

  it('收到 status 终态事件后关闭连接且不再重连', () => {
    render(<Probe />)
    const source = FakeEventSource.latest()
    act(() => source.emit('status', { status: 'SUCCESS' }))

    expect(source.readyState).toBe(2)
    act(() => {
      vi.advanceTimersByTime(30000)
    })
    expect(FakeEventSource.instances).toHaveLength(1)
  })

  it('active=false 时不建立连接', () => {
    render(<Probe active={false} />)
    expect(FakeEventSource.instances).toHaveLength(0)
  })
})
