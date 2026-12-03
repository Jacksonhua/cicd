import { render, screen, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it } from 'vitest'
import type { BuildResponse, DeployRecordResponse, Project } from '../../api/types'
import { ProjectsPage, type ProjectSummary } from '../../pages/ProjectsPage'

const project: Project = {
  id: 7,
  name: '订单服务',
  slug: 'order-service',
  repoUrl: 'https://git.example.com/team/order.git',
}

const latest: BuildResponse = {
  id: 42,
  projectId: 7,
  projectSlug: 'order-service',
  buildNo: 12,
  status: 'FAILED',
  triggerType: 'MANUAL',
  triggerBy: 'alice',
  branch: 'main',
  commitSha: 'a1b2c3d',
  commitSubject: 'fix: 库存扣减',
  pomVersion: '1.2.0',
  tagName: 'v1.2.0-261201-01',
  imageRef: 'registry.example.com/team/order-service:v1.2.0-261201-01',
  currentStage: 'BUILD',
  errorStage: 'BUILD',
  errorMessage: 'mvn 退出码 1',
  logPath: '/data/logs/order-service/12.log',
  startedAt: '2026-12-01T10:00:00',
  finishedAt: '2026-12-01T10:02:05',
  durationMs: 125000,
  stages: [],
}

const lastDeploy: DeployRecordResponse = {
  id: 3,
  projectId: 7,
  buildId: 41,
  imageRef: 'registry.example.com/team/order-service:v1.2.0-261130-02',
  status: 'SUCCESS',
  message: null,
  createdAt: '2026-12-01T09:12:00',
}

const summaries: ProjectSummary[] = [{ project, latest, lastDeploy }]

function renderPage() {
  return render(
    <MemoryRouter>
      <ProjectsPage load={async () => summaries} />
    </MemoryRouter>,
  )
}

describe('ProjectsPage', () => {
  it('卡片展示最近构建状态、构建号、镜像 tag 与最后部署时间', async () => {
    renderPage()

    expect(await screen.findByText('订单服务')).toBeInTheDocument()
    expect(screen.getByText('order-service')).toBeInTheDocument()
    expect(screen.getByText('#12')).toBeInTheDocument()
    expect(screen.getByText('失败')).toBeInTheDocument()
    expect(screen.getByText('v1.2.0-261201-01')).toBeInTheDocument()
    expect(screen.getByText(/最后部署 2026-12-01 09:12/)).toBeInTheDocument()
  })

  it('没有构建记录时显示提示而不是破图', async () => {
    render(
      <MemoryRouter>
        <ProjectsPage load={async () => [{ project, latest: null, lastDeploy: null }]} />
      </MemoryRouter>,
    )
    expect(await screen.findByText('还没有构建')).toBeInTheDocument()
  })

  it('点击新建项目弹出对话框', async () => {
    renderPage()
    const button = await screen.findByRole('button', { name: /新建项目/ })
    fireEvent.click(button)
    expect(await screen.findByRole('dialog')).toBeInTheDocument()
    expect(screen.getByLabelText('仓库地址')).toHaveAttribute(
      'placeholder',
      'https://git.example.com/team/app.git',
    )
  })
})
