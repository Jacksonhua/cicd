import { describe, expect, it } from 'vitest'
import type { StageResponse } from '../api/types'
import { applyLogEvent, emptyLog, isTerminal, upsertStage } from './build'

describe('applyLogEvent', () => {
  it('首帧按序追加并记录 offset', () => {
    const state = applyLogEvent(emptyLog, { offset: 120, lines: ['a', 'b', 'c'] })
    expect(state.lines).toEqual(['a', 'b', 'c'])
    expect(state.offset).toBe(120)
  })

  it('多帧按 arriving 顺序拼接，不覆盖已有行', () => {
    const first = applyLogEvent(emptyLog, { offset: 120, lines: ['[BUILD] 1'] })
    const second = applyLogEvent(first, { offset: 240, lines: ['[BUILD] 2', '[BUILD] 3'] })
    expect(second.lines).toEqual(['[BUILD] 1', '[BUILD] 2', '[BUILD] 3'])
    expect(second.offset).toBe(240)
  })

  it('offset 回退的重复投递被丢弃（重连不产生重复行）', () => {
    const state = applyLogEvent(emptyLog, { offset: 240, lines: ['x'] })
    const replay = applyLogEvent(state, { offset: 120, lines: ['x', 'x'] })
    expect(replay).toBe(state)
  })

  it('空行帧只推进 offset，不追加空行', () => {
    const state = applyLogEvent({ lines: ['x'], offset: 10 }, { offset: 40, lines: [] })
    expect(state.lines).toEqual(['x'])
    expect(state.offset).toBe(40)
  })
})

describe('upsertStage', () => {
  const clone: StageResponse = {
    stage: 'CLONE',
    status: 'SUCCESS',
    exitCode: 0,
    message: null,
    startedAt: '2026-12-01T10:00:00',
    finishedAt: '2026-12-01T10:00:30',
  }

  it('更新已有阶段的状态与消息', () => {
    const next = upsertStage([clone], { stage: 'CLONE', status: 'FAILED', message: 'git 退出码 128' })
    expect(next).toHaveLength(1)
    expect(next[0].status).toBe('FAILED')
    expect(next[0].message).toBe('git 退出码 128')
  })

  it('收到未知阶段时追加，不覆盖', () => {
    const next = upsertStage([clone], { stage: 'BUILD', status: 'RUNNING', message: null })
    expect(next.map((stage) => stage.stage)).toEqual(['CLONE', 'BUILD'])
  })

  it('message 为 null 时保留原消息', () => {
    const withMessage = { ...clone, message: '既有信息' }
    const next = upsertStage([withMessage], { stage: 'CLONE', status: 'WARNING', message: null })
    expect(next[0].message).toBe('既有信息')
  })
})

describe('isTerminal', () => {
  it('四种终态返回 true，运行中与排队返回 false', () => {
    expect(isTerminal('SUCCESS')).toBe(true)
    expect(isTerminal('FAILED')).toBe(true)
    expect(isTerminal('CANCELLED')).toBe(true)
    expect(isTerminal('INTERRUPTED')).toBe(true)
    expect(isTerminal('RUNNING')).toBe(false)
    expect(isTerminal('QUEUED')).toBe(false)
  })
})
