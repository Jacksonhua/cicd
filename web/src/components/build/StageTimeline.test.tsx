import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { StageResponse } from '../../api/types'
import { StageTimeline } from './StageTimeline'

const stages: StageResponse[] = [
  {
    stage: 'CLONE',
    status: 'SUCCESS',
    exitCode: 0,
    message: null,
    startedAt: '2026-12-01T10:00:00',
    finishedAt: '2026-12-01T10:00:30',
  },
  {
    stage: 'BUILD',
    status: 'FAILED',
    exitCode: 1,
    message: 'mvn 退出码 1，见日志末 50 行',
    startedAt: '2026-12-01T10:00:30',
    finishedAt: '2026-12-01T10:02:05',
  },
  {
    stage: 'TAG',
    status: 'SKIPPED',
    exitCode: null,
    message: null,
    startedAt: null,
    finishedAt: null,
  },
]

describe('StageTimeline', () => {
  it('始终渲染 7 个阶段，缺失的按待执行补齐', () => {
    render(<StageTimeline stages={stages} currentStage="BUILD" />)
    const items = within(screen.getByTestId('stage-timeline')).getAllByRole('listitem')
    expect(items).toHaveLength(7)
    expect(screen.getByText('拉代码')).toBeInTheDocument()
    expect(screen.getByText('启动容器')).toBeInTheDocument()
  })

  it('失败阶段显示退出码与错误信息', () => {
    render(<StageTimeline stages={stages} currentStage="BUILD" />)
    expect(screen.getByText('退出码 1')).toBeInTheDocument()
    expect(screen.getByText('mvn 退出码 1，见日志末 50 行')).toBeInTheDocument()
  })

  it('展示阶段耗时，跳过阶段显示 —', () => {
    render(<StageTimeline stages={stages} currentStage={null} />)
    expect(screen.getByText('耗时 30s')).toBeInTheDocument()
    expect(screen.getByText('耗时 1m 35s')).toBeInTheDocument()
    expect(screen.getAllByText('耗时 —').length).toBeGreaterThanOrEqual(4)
  })
})
