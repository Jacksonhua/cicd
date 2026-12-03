import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import type { Project, ProjectRequest } from '../../api/types'
import { CONVENTIONS } from '../../lib/conventions'
import { SettingsForm } from './SettingsForm'

const project: Project = {
  id: 1,
  name: '订单服务',
  slug: 'order-service',
  repoUrl: 'https://git.example.com/team/order.git',
}

function renderForm(onSubmit = vi.fn<(body: ProjectRequest) => void>()) {
  render(
    <SettingsForm
      project={project}
      credentials={[{ id: 3, name: 'deploy-key', type: 'SSH_KEY', username: 'git', hasSecret: true }]}
      registries={[{ id: 5, name: 'aliyun', host: 'registry.example.com', namespace: 'team', username: 'robot', hasPassword: true }]}
      submitting={false}
      error={null}
      onSubmit={onSubmit}
    />,
  )
  return onSubmit
}

describe('SettingsForm', () => {
  it('空字段用灰色 placeholder 展示约定值，文案与 AGENTS.md 约定表一致', () => {
    renderForm()

    expect(screen.getByLabelText('默认分支')).toHaveAttribute('placeholder', 'main')
    expect(screen.getByLabelText('构建命令')).toHaveAttribute('placeholder', 'mvn -B -DskipTests clean package')
    expect(screen.getByLabelText('产物匹配')).toHaveAttribute('placeholder', 'target/*.jar')
    expect(screen.getByLabelText('Dockerfile 路径')).toHaveAttribute('placeholder', 'Dockerfile')
    expect(screen.getByLabelText('compose 路径')).toHaveAttribute('placeholder', 'docker-compose.yml')
    expect(screen.getByLabelText('环境名')).toHaveAttribute('placeholder', 'prod')
    expect(CONVENTIONS.composeSearchOrder).toBe(
      'docker-compose.yml → compose.yml → docker-compose.yaml',
    )
  })

  it('留空提交 null，显式填写才进入请求体', () => {
    const onSubmit = renderForm()

    fireEvent.change(screen.getByLabelText('默认分支'), { target: { value: 'develop' } })
    fireEvent.change(screen.getByLabelText('镜像名'), { target: { value: 'order-api' } })
    fireEvent.submit(screen.getByRole('button', { name: '保存' }).closest('form')!)

    expect(onSubmit).toHaveBeenCalledTimes(1)
    const body = onSubmit.mock.calls[0][0]
    expect(body.defaultBranch).toBe('develop')
    expect(body.imageName).toBe('order-api')
    expect(body.buildCommand).toBeNull()
    expect(body.jarGlob).toBeNull()
    expect(body.dockerfilePath).toBeNull()
    expect(body.composePath).toBeNull()
    expect(body.envName).toBeNull()
    expect(body.tagPushEnabled).toBeNull()
    expect(body.deployEnabled).toBeNull()
    expect(body.gitCredentialId).toBeNull()
    expect(body.registryId).toBeNull()
  })

  it('三态开关选"约定"时提交 null，选具体值才提交布尔', () => {
    const onSubmit = renderForm()
    fireEvent.change(screen.getByLabelText('推送 tag'), { target: { value: 'false' } })
    fireEvent.submit(screen.getByRole('button', { name: '保存' }).closest('form')!)

    expect(onSubmit.mock.calls[0][0].tagPushEnabled).toBe(false)
    expect(onSubmit.mock.calls[0][0].deployEnabled).toBeNull()
  })
})
