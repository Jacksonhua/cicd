import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../api/client'
import type { PreviewResponse } from '../../api/types'
import { PreviewDrawer } from './PreviewDrawer'

const preview: PreviewResponse = {
  slug: 'order-service',
  settings: {
    slug: 'order-service',
    branch: 'main',
    buildCommand: 'mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package',
    jarGlob: 'target/*.jar',
    modulePath: null,
    dockerfilePath: 'Dockerfile',
    composeFileName: 'docker-compose.yml',
    imageRepo: 'registry.example.com/team/order-service',
    tagPushEnabled: true,
    deployEnabled: true,
    envName: 'prod',
  },
  variables: [
    { key: 'spring.datasource.password', value: '********', secret: true },
    { key: 'app.port', value: '8080', secret: false },
  ],
  files: [
    {
      name: 'app-env',
      format: 'ENV',
      anchor: 'DEPLOY',
      targetPath: '.env',
      content: 'APP_PORT=8080\nSPRING_DATASOURCE_PASSWORD="********"\n',
    },
  ],
}

describe('PreviewDrawer', () => {
  it('展示最终设置、镜像地址与按锚点分组的渲染结果', async () => {
    render(<PreviewDrawer projectId={1} open onClose={vi.fn()} load={async () => preview} />)

    expect(await screen.findByText('解析预览')).toBeInTheDocument()
    expect(screen.getByText('registry.example.com/team/order-service')).toBeInTheDocument()
    expect(screen.getByText('DEPLOY · 阶段 6 渲染 → 部署目录')).toBeInTheDocument()
    expect(screen.getByText('BUILD · 阶段 1 渲染 → 构建工作区')).toBeInTheDocument()
    expect(screen.getByText(/SPRING_DATASOURCE_PASSWORD="\*{8}"/)).toBeInTheDocument()
    expect(screen.getByText('{CICD_HOME}/deploy/order-service')).toBeInTheDocument()
  })

  it('BUILD 锚点为空时说明原因，不伪造数据', async () => {
    render(<PreviewDrawer projectId={1} open onClose={vi.fn()} load={async () => preview} />)
    expect(await screen.findByText('预览接口只返回 DEPLOY 锚点的文件')).toBeInTheDocument()
  })

  it('渲染失败时展示后端 RENDER_FAILED 的消息', async () => {
    render(
      <PreviewDrawer
        projectId={1}
        open
        onClose={vi.fn()}
        load={async () => {
          throw new ApiError(400, 'RENDER_FAILED', '变量 key 层级冲突: app 与 app.name')
        }}
      />,
    )
    expect(await screen.findByText('变量 key 层级冲突: app 与 app.name')).toBeInTheDocument()
  })

  it('关闭状态不渲染内容', () => {
    render(<PreviewDrawer projectId={1} open={false} onClose={vi.fn()} load={async () => preview} />)
    expect(screen.queryByText('解析预览')).not.toBeInTheDocument()
  })
})
