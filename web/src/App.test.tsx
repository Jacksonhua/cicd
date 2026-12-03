import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it } from 'vitest'
import App from './App'

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <App />
    </MemoryRouter>,
  )
}

describe('App', () => {
  it('渲染侧边导航并给出中文品牌名', () => {
    renderAt('/nope')
    expect(screen.getByText('CI/CD 控制台')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '项目' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: '全局设置' })).toBeInTheDocument()
  })

  it('未知路由显示 404 而不是白屏', () => {
    renderAt('/nope')
    expect(screen.getByText('页面不存在')).toBeInTheDocument()
  })

  // 这条只断言"没落到 404"，不绑死某个页面的标题：
  // T3 起 /projects 会换成真实页面，断言页面文案会让测试随实现漂移。
  it('根路径重定向到项目列表而不是 404', () => {
    renderAt('/')
    expect(screen.queryByText('页面不存在')).not.toBeInTheDocument()
  })
})
