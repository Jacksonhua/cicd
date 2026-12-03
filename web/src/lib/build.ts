import type { BuildStatus, StageEventPayload, StageResponse } from '../api/types'

export interface LogState {
  lines: string[]
  offset: number
}

export const emptyLog: LogState = { lines: [], offset: 0 }

export interface LogPayload {
  offset: number
  lines: string[]
}

// offset 是「已消费到的位置」，直接回传给 ?offset= 做增量。
// 若 M3 最终把 offset 定义为「本帧起点」，只需把下一行替换为：
//   const next = payload.offset + payload.lines.length
export function applyLogEvent(state: LogState, payload: LogPayload): LogState {
  if (payload.offset < state.offset) {
    // 重连时的重复投递：丢弃，避免日志重复
    return state
  }
  if (payload.lines.length === 0) {
    return payload.offset === state.offset ? state : { lines: state.lines, offset: payload.offset }
  }
  return { lines: [...state.lines, ...payload.lines], offset: payload.offset }
}

export function upsertStage(stages: StageResponse[], event: StageEventPayload): StageResponse[] {
  const exists = stages.some((stage) => stage.stage === event.stage)
  if (!exists) {
    return [
      ...stages,
      {
        stage: event.stage,
        status: event.status,
        exitCode: null,
        message: event.message,
        startedAt: null,
        finishedAt: null,
      },
    ]
  }
  return stages.map((stage) =>
    stage.stage === event.stage
      ? { ...stage, status: event.status, message: event.message ?? stage.message }
      : stage,
  )
}

export function isTerminal(status: BuildStatus): boolean {
  return (
    status === 'SUCCESS' || status === 'FAILED' || status === 'CANCELLED' || status === 'INTERRUPTED'
  )
}
