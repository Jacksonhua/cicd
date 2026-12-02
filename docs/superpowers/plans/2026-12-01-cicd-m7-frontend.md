# M7 前端与交付 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 交付可上线的 React 控制台（项目、设置、变量、配置输出、解析预览、构建详情实时日志），并把前端产物打进后端单 jar，附 nginx + systemd 交付说明。

**Architecture:** `web/` 是独立的 Vite 应用，只在浏览器里做"读接口 + 渲染"，不做任何业务推导。所有默认值来自后端（`null` = 用约定），前端**不复制**任何约定到数据库或请求体；placeholder 只是文案提示，留空提交 `null`。SSE 连接自持 offset，断线用指数退避重连只补增量。生产态前端产物落进 `backend/src/main/resources/static`，由同一个 Spring Boot 进程提供静态文件，nginx 只做反代与认证。

**Tech Stack:** Node 20+、Vite 5、React 18、TypeScript 5（strict）、Tailwind CSS 3、React Router 6、lucide-react（唯一图标库）、Vitest 2 + React Testing Library（测试）。不引入 UI 组件库、不引入状态管理库、不引入 msw。

## Global Constraints

承接 M1/M2 全部约束，并新增：

- **Node 20+、npm 10+**；`web/package-lock.json` 必须提交，CI/构建一律 `npm ci`
- TypeScript `strict: true`，`noUnusedLocals` / `noUnusedParameters` 打开；`npm run build` 前先 `tsc --noEmit`
- 不引入重型 UI 框架（无 Ant Design / MUI / shadcn 依赖），只用 Tailwind + `src/components/ui` 里少量自研原语
- 图标只用 `lucide-react`，不引入第二个图标库，不用 emoji 当图标
- **不引入状态管理库**（无 Redux/Zustand/Jotai）。理由与做法见「Architecture」，数据加载统一走 `useAsync` + 原生 `fetch`
- 所有 HTTP 调用只经过 `src/api/client.ts`；组件里禁止直接 `fetch()`
- 前端不硬编码 `http://localhost:8080`：开发走 Vite proxy，生产同源，`client.ts` 的 base 只允许 `import.meta.env.VITE_API_BASE` 覆盖
- 不重新设计接口。只消费 `docs/superpowers/plans/_shared-contract.md` 第 4 节的路径与字段名；字段名大小写、`stages[]` 形状、SSE 事件名一字不改
- **敏感值永不在前端判断或拼装**：`********` 由后端返回（M1 预览、M3 日志 sink），前端只负责原样显示，不做客户端打码
- 文本文件一律 LF（`.gitattributes` 已由 M1 建立）；TSX 里不要出现 `\r\n`
- 时间字段后端返回 `LocalDateTime`（无时区）。前端按字符串切片展示，**不做时区换算**（原因见 `formatDateTime`）
- 界面语言中文，术语与 `AGENTS.md` 一致（约定、阶段、构建号、镜像 tag）
- 不做登录：前端不实现登录页、不发送任何认证头
- 每个 Task 结束必须 `cd web && npm test` 全绿

## 视觉规范（已定稿，优先于任何默认审美）

参考实现：`docs/mockups/preview.html`（四屏可切换），截图在 `docs/mockups/shots/`。若本计划其它段落与本节冲突，**以本节为准**。

**方向**：工程图纸 / 工单票据。米白纸底、墨线分隔、等宽字承载数据，全局只有一个信号色。禁止渐变、禁止彩色阴影、禁止圆角卡片堆叠、禁止紫色系。

**设计令牌**（写进 `web/tailwind.config.ts` 的 `theme.extend`，不要散落在组件里）：

| 令牌 | 值 | 用途 |
|---|---|---|
| `paper` | `#F2EFE6` | 页面底色 |
| `paper-2` | `#E8E3D6` | 次级底、表头、chip 底 |
| `ink` | `#15150F` | 主文字、边框 |
| `ink-2` | `#3D3B31` | 正文次级 |
| `ink-3` | `#6B6659` | 元信息、placeholder |
| `rule` | `#CFC6B4` | 主分隔线 |
| `rule-2` | `#DCD5C4` | 行内细线 |
| `signal` | `#C2410C` | 运行中 / 当前阶段 / 强调，**全站唯一强调色** |
| `ok` | `#2C6350` | 成功 |
| `bad` | `#9E2B1F` | 失败 |
| `warn` | `#9A6A0B` | 警告（tag 推送失败等） |
| `term` | `#13130F` | 日志/代码面板底 |
| `term-line` | `#2A2A21` | 终端内分隔线 |
| `term-ink` | `#E6E1D3` | 终端文字 |

**字体**：`display` 用 `Bahnschrift SemiCondensed`，正文 `Bahnschrift`（回退 `Microsoft YaHei UI`），数据/路径/日志统一 `Cascadia Code`（回退 `Consolas`）。**不要**引入 Inter/Roboto/系统默认栈，也不要加载网络字体（内网部署）。

**结构**：60px 顶栏（品牌 + 面包屑 + 运行时状态）→ 212px 左侧栏（编号导航 + 底部运行时信息）→ 内容区。内容区标题 38px、基准字号 13px、行高 1.5。

**组件规则**：

- 按钮为直角矩形，主按钮黑底纸色字，次按钮透明底 1px 墨线，hover 才变底
- 所有分隔用 1px 实线，不用阴影表达层级
- 状态必须**三重编码**：颜色 + 符号（● ▲ – ○）+ 文字；禁止只靠颜色
- 表格无斑马纹，行底 1px `rule-2`；表头 8.5px 大写字距
- placeholder 一律用 `ink-3`，并在页头写明"灰色是本次实际生效的值"
- 日志面板：深底、12px 等宽、`[STAGE]` 前缀灰、命令 `$` 高亮、成功 `ok` 色、失败 `bad` 色

**四屏信息结构（已批准，不得删减）**：

1. 项目页 = 指标带（运行中/排队/今日成功/今日失败）+ 2×N 项目卡片（左 3px 状态条）+ 最近构建表（项目/#/状态/停在阶段/tag/耗时/开始）
2. 设置页 = 左侧分节导航 + 表单（留空即约定）+ 右侧常驻「当前解析结果」面板
3. 构建页 = 左侧 7 阶段时间线（序号/名称/状态/耗时）+ 右侧 `build.log` 实时终端 + 底部 SSE 状态条
4. 预览页 = 左侧解析结果（命令/工作区/部署目录/镜像）+ 右侧 `.env` 与 `application-prod.yml` 代码面板，敏感值为 `********`

## 与共享契约的对应

本计划**不新增、不改名**任何接口。消费清单：

| 用途 | 接口 | 出处 |
|---|---|---|
| 项目列表/详情/新建/更新/删除 | `GET/POST /api/projects`、`GET/PUT/DELETE /api/projects/{id}` | M1 |
| 变量表 | `GET/POST /api/projects/{id}/variables`、`DELETE /api/projects/{id}/variables/{key}` | M1 |
| 配置输出 | `GET/POST /api/projects/{id}/config-outputs`、`PUT/DELETE /api/projects/{id}/config-outputs/{id}` | M1 |
| 解析预览 | `GET /api/projects/{id}/preview` | M1 |
| 凭证 / 镜像仓库 | `GET/POST /api/credentials`、`GET/POST /api/registries` | M1 |
| 构建列表/详情/阶段 | `GET /api/builds?projectId&status&page&size`、`GET /api/builds/{id}`、`GET /api/builds/{id}/stages` | 契约 §4 |
| 触发/取消/重推 tag | `POST /api/projects/{projectId}/builds`、`POST /api/builds/{id}/cancel`、`POST /api/builds/{id}/retag` | 契约 §4 |
| 实时日志 | `GET /api/builds/{id}/stream?offset=N`（事件 `log` / `stage` / `status`） | 契约 §3、§4 |
| 日志下载 | `GET /api/builds/{id}/log` | 契约 §4 |
| 部署记录 | `GET /api/projects/{projectId}/deploys`、`POST /api/projects/{projectId}/deploys` | 契约 §4 |

契约未固定、由本计划显式假设的三处（**不改契约，只登记消费方假设**）：

1. **`log` 事件里的 `offset`**：本计划按「**已消费到的位置**」解释，即下一帧请求直接用它做 `?offset=`。`applyLogEvent` 对 offset 做单调保护，忽略回退值；若 M3 最终实现为「本片起点」，只需改 `web/src/lib/build.ts` 里的一行（代码内已标注）。
2. **`Page<BuildResponse>` 的形状**：按 Spring Data `Page` 默认序列化取 `content / totalElements / totalPages / number / size`，前端只读 `content`。
3. **`DeployRecordResponse` 字段**：契约只给了名字。前端取 `deploy_record` 表已定义列的最小投影（`id, projectId, buildId, imageRef, status, message, createdAt`），不新增语义、不加计算字段。

另外两处**已知契约行为**，前端按现状适配，不算偏差：

- `GET /api/projects/{id}/preview` 只返回 `anchor=DEPLOY` 的文件（M1 Task 11 明确）。抽屉对 `BUILD` 分组显示"预览不返回该锚点"的说明，不伪造数据。
- `GET /api/builds/{id}` 才带 `stages[]`，列表接口不带。构建列表页不渲染阶段。

## 文件结构

```
web/
  index.html
  package.json
  package-lock.json                  npm ci 的依据
  postcss.config.js
  tailwind.config.js
  tsconfig.json
  vite.config.ts                     proxy /api → 8080；outDir → backend static
  vite.config.test.ts                构建落点与代理的守卫测试
  .gitignore
  src/
    main.tsx
    App.tsx                          路由表
    index.css
    vite-env.d.ts
    api/
      types.ts                       共享契约的前端投影（唯一类型真相）
      client.ts                      fetch 封装 + ApiError + NetworkError
      endpoints.ts                   资源级函数（唯一调用出口）
    hooks/
      useAsync.ts                    原生 fetch + useState/useEffect
      useEventSource.ts              useBuildStream：offset 增量 + 退避重连
    lib/
      cn.ts                          类名拼接
      format.ts                       时间/耗时格式化（无时区换算）
      conventions.ts                  约定 placeholder 文案（对应 AGENTS.md 表）
      parseVariables.ts               key=value 逐行导入解析
      grouping.ts                     anchor 分组
      build.ts                        applyLogEvent / upsertStage / isTerminal
    components/
      layout/AppShell.tsx
      ui/Button.tsx  Input.tsx  Select.tsx  Textarea.tsx  Field.tsx
         Dialog.tsx  Card.tsx  Badge.tsx  Spinner.tsx  EmptyState.tsx
      projects/ProjectCard.tsx  NewProjectDialog.tsx
      settings/SettingsForm.tsx  form.ts
      variables/VariableTable.tsx  PasteImportDialog.tsx
      config/ConfigOutputTable.tsx  ConfigOutputDialog.tsx
      preview/PreviewDrawer.tsx
      build/StatusBadge.tsx  StageTimeline.tsx  LogPanel.tsx
    pages/
      ProjectsPage.tsx
      ProjectLayout.tsx
      ProjectSettingsPage.tsx
      ProjectVariablesPage.tsx
      ProjectConfigOutputsPage.tsx
      ProjectBuildsPage.tsx
      ProjectDeploysPage.tsx
      BuildDetailPage.tsx
      GlobalSettingsPage.tsx
      NotFoundPage.tsx
      ComingSoonPage.tsx               T1 占位，T8 删除
    test/
      setup.ts
      fakeEventSource.ts
  src/**/*.test.ts(x)                 与被测文件同目录
backend/
  pom.xml                             增加 -Pfrontend profile
  src/main/java/com/local/cicd/web/SpaForwardController.java
ops/
  nginx/cicd.conf
  systemd/cicd.service
  cicd.env.example
.gitignore                            忽略 web/dist、web/node_modules、backend static
```

---

### Task 1: `web/` 脚手架与路由外壳

**Files:**
- Create: `web/package.json`
- Create: `web/index.html`
- Create: `web/tsconfig.json`
- Create: `web/vite.config.ts`
- Create: `web/postcss.config.js`
- Create: `web/tailwind.config.js`
- Create: `web/.gitignore`
- Create: `web/src/vite-env.d.ts`
- Create: `web/src/index.css`
- Create: `web/src/main.tsx`
- Create: `web/src/App.tsx`
- Create: `web/src/test/setup.ts`
- Create: `web/src/components/layout/AppShell.tsx`
- Create: `web/src/pages/NotFoundPage.tsx`
- Create: `web/src/pages/ComingSoonPage.tsx`
- Test: `web/src/App.test.tsx`

**Interfaces:**
- Consumes: 无
- Produces: `App`（路由表，后续任务往里加路由）、`AppShell`（`<Outlet/>` 容器）、`npm run dev|build|test`、`vite.config.ts` 的 `build.outDir` 与 `server.proxy`

- [ ] **Step 1: 写失败的冒烟测试**

`web/src/App.test.tsx`：

```tsx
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
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test`（首次先执行 Step 3 的 `npm install` 生成依赖与 lock）
Expected: FAIL，找不到 `./App`

- [ ] **Step 3: 写工程配置**

`web/package.json`：

```json
{
  "name": "cicd-web",
  "private": true,
  "version": "0.1.0",
  "type": "module",
  "engines": {
    "node": ">=20",
    "npm": ">=10"
  },
  "scripts": {
    "dev": "vite",
    "build": "tsc --noEmit && vite build",
    "preview": "vite preview",
    "typecheck": "tsc --noEmit",
    "test": "vitest run",
    "test:watch": "vitest"
  },
  "dependencies": {
    "lucide-react": "^0.451.0",
    "react": "^18.3.1",
    "react-dom": "^18.3.1",
    "react-router-dom": "^6.26.2"
  },
  "devDependencies": {
    "@testing-library/jest-dom": "^6.5.0",
    "@testing-library/react": "^16.0.1",
    "@testing-library/user-event": "^14.5.2",
    "@types/node": "^22.7.4",
    "@types/react": "^18.3.11",
    "@types/react-dom": "^18.3.0",
    "@vitejs/plugin-react": "^4.3.2",
    "autoprefixer": "^10.4.20",
    "jsdom": "^25.0.1",
    "postcss": "^8.4.47",
    "tailwindcss": "^3.4.13",
    "typescript": "^5.6.2",
    "vite": "^5.4.8",
    "vitest": "^2.1.2"
  }
}
```

`web/vite.config.ts`（关键三处：proxy、`outDir`、`emptyOutDir`）：

```ts
import react from '@vitejs/plugin-react'
import { resolve } from 'node:path'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      // 开发态前端 5173，后端 8080；只代理 /api，静态资源由 Vite 自己出
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
  build: {
    // 生产态直接产出到后端静态目录，一个 jar 提供页面 + 接口
    outDir: resolve(__dirname, '../backend/src/main/resources/static'),
    // 该目录是构建产物，必须清空，否则会残留上一个版本的 hash 资源
    emptyOutDir: true,
    sourcemap: false,
  },
  test: {
    environment: 'jsdom',
    globals: true,
    clearMocks: true,
    setupFiles: ['./src/test/setup.ts'],
    css: false,
  },
})
```

`web/tsconfig.json`：

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "lib": ["ES2022", "DOM", "DOM.Iterable"],
    "module": "ESNext",
    "moduleResolution": "bundler",
    "jsx": "react-jsx",
    "strict": true,
    "noUnusedLocals": true,
    "noUnusedParameters": true,
    "noFallthroughCasesInSwitch": true,
    "noEmit": true,
    "skipLibCheck": true,
    "isolatedModules": true,
    "resolveJsonModule": true,
    "allowImportingTsExtensions": false,
    "types": ["node", "vitest/globals", "@testing-library/jest-dom"]
  },
  "include": ["src", "vite.config.ts", "vite.config.test.ts"]
}
```

`web/postcss.config.js`：

```js
export default {
  plugins: {
    tailwindcss: {},
    autoprefixer: {},
  },
}
```

`web/tailwind.config.js`：

```js
/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{ts,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        mono: ['JetBrains Mono', 'Cascadia Mono', 'Consolas', 'monospace'],
      },
    },
  },
  plugins: [],
}
```

`web/.gitignore`：

```
node_modules/
dist/
coverage/
*.local
```

`web/index.html`：

```html
<!doctype html>
<html lang="zh-CN" class="h-full">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <title>CI/CD 控制台</title>
  </head>
  <body class="h-full">
    <div id="root" class="h-full"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

`web/src/index.css`：

```css
@tailwind base;
@tailwind components;
@tailwind utilities;

:root {
  color-scheme: dark;
}

html,
body,
#root {
  height: 100%;
}

body {
  @apply bg-slate-950 text-slate-100 antialiased;
}
```

`web/src/vite-env.d.ts`：

```ts
/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_API_BASE?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
```

`web/src/test/setup.ts`：

```ts
import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

afterEach(() => {
  cleanup()
})
```

Run: `cd web && npm install`
Expected: 生成 `node_modules/` 与 `package-lock.json`

- [ ] **Step 4: 写入口、外壳与占位页**

`web/src/main.tsx`：

```tsx
import React from 'react'
import ReactDOM from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import App from './App'
import './index.css'

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <BrowserRouter>
      <App />
    </BrowserRouter>
  </React.StrictMode>,
)
```

`web/src/components/layout/AppShell.tsx`：

```tsx
import { Boxes, Settings } from 'lucide-react'
import { NavLink, Outlet } from 'react-router-dom'
import { cn } from '../../lib/cn'

const navItem = 'flex items-center gap-2 rounded-md px-3 py-1.5 text-sm transition-colors'

export function AppShell() {
  return (
    <div className="flex min-h-full flex-col bg-slate-950">
      <header className="border-b border-slate-800 bg-slate-900/60">
        <div className="mx-auto flex h-14 max-w-7xl items-center gap-6 px-6">
          <span className="flex items-center gap-2 text-sm font-semibold tracking-wide text-slate-100">
            <Boxes className="h-4 w-4 text-sky-400" />
            CI/CD 控制台
          </span>
          <nav className="flex items-center gap-1">
            <NavLink
              to="/projects"
              className={({ isActive }) =>
                cn(navItem, isActive ? 'bg-slate-800 text-slate-100' : 'text-slate-400 hover:text-slate-200')
              }
            >
              <Boxes className="h-4 w-4" />
              项目
            </NavLink>
            <NavLink
              to="/settings"
              className={({ isActive }) =>
                cn(navItem, isActive ? 'bg-slate-800 text-slate-100' : 'text-slate-400 hover:text-slate-200')
              }
            >
              <Settings className="h-4 w-4" />
              全局设置
            </NavLink>
          </nav>
        </div>
      </header>
      <main className="mx-auto w-full max-w-7xl flex-1 px-6 py-8">
        <Outlet />
      </main>
      <footer className="border-t border-slate-800 px-6 py-3 text-center text-xs text-slate-600">
        自托管 Java/Maven CI/CD · 构建区可删，部署目录不能删
      </footer>
    </div>
  )
}
```

`web/src/pages/NotFoundPage.tsx`：

```tsx
import { FileQuestion } from 'lucide-react'
import { Link } from 'react-router-dom'

export function NotFoundPage() {
  return (
    <div className="flex flex-col items-center gap-3 py-24 text-center">
      <FileQuestion className="h-8 w-8 text-slate-600" />
      <h1 className="text-lg font-semibold text-slate-200">页面不存在</h1>
      <p className="text-sm text-slate-500">这个地址没有对应的页面。</p>
      <Link to="/projects" className="text-sm text-sky-400 hover:text-sky-300">
        返回项目列表
      </Link>
    </div>
  )
}
```

`web/src/pages/ComingSoonPage.tsx`（T3–T7 逐条替换，T8 删除）：

```tsx
export function ComingSoonPage({ title }: { title: string }) {
  return <h1 className="text-lg font-semibold text-slate-200">{title}</h1>
}
```

`web/src/App.tsx`：

```tsx
import { Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/layout/AppShell'
import { ComingSoonPage } from './pages/ComingSoonPage'
import { NotFoundPage } from './pages/NotFoundPage'

export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="/projects" element={<ComingSoonPage title="项目列表" />} />
        <Route path="/settings" element={<ComingSoonPage title="全局设置" />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}
```

`web/src/lib/cn.ts`（`AppShell` 依赖，先建出来）：

```ts
export function cn(...parts: Array<string | false | null | undefined>): string {
  return parts.filter(Boolean).join(' ')
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（3 个用例）

Run: `cd web && npm run typecheck`
Expected: 无错误

- [ ] **Step 6: Commit**

```bash
git add web
git commit -m "chore: 初始化 Vite + React + TS + Tailwind 前端骨架"
```

---

### Task 2: 共享契约类型与 API 客户端

**Files:**
- Create: `web/src/api/types.ts`
- Create: `web/src/api/client.ts`
- Create: `web/src/api/endpoints.ts`
- Test: `web/src/api/client.test.ts`

**Interfaces:**
- Consumes: 共享契约 §2（状态机枚举）、§4（REST 字段）、§6（错误码）
- Produces:
  - `ApiError { status: number; code: string; message: string }`（`Error` 子类）
  - `NetworkError`（连不上后端，与业务错误区分）
  - `request<T>(path, { method, body, signal }) : Promise<T>`
  - `errorMessage(e: unknown) : string`
  - `api.*`（`api.projects` / `api.variables` / `api.configOutputs` / `api.builds` / `api.deploys` / `api.credentials` / `api.registries`）

- [ ] **Step 1: 写失败的客户端测试**

`web/src/api/client.test.ts`：

```ts
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError, NetworkError, errorMessage, request } from './client'

function stubFetch(status: number, body: string | null) {
  const fn = vi.fn().mockResolvedValue(new Response(body, { status }))
  vi.stubGlobal('fetch', fn)
  return fn
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('request', () => {
  it('解析 JSON 成功响应', async () => {
    stubFetch(200, JSON.stringify({ id: 1, name: 'demo' }))
    await expect(request<{ id: number; name: string }>('/api/projects/1')).resolves.toEqual({
      id: 1,
      name: 'demo',
    })
  })

  it('204 返回 undefined，不尝试解析 JSON', async () => {
    stubFetch(204, null)
    await expect(request<void>('/api/projects/1', { method: 'DELETE' })).resolves.toBeUndefined()
  })

  it('把后端 ApiError 结构还原成 ApiError', async () => {
    stubFetch(404, JSON.stringify({ status: 404, code: 'PROJECT_NOT_FOUND', message: '项目不存在: 9' }))
    const error = await request('/api/projects/9').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(404)
    expect((error as ApiError).code).toBe('PROJECT_NOT_FOUND')
    expect((error as ApiError).message).toBe('项目不存在: 9')
  })

  it('非 JSON 错误体退化为 HTTP_{status}', async () => {
    stubFetch(502, '<html>bad gateway</html>')
    const error = (await request('/api/projects').catch((e: unknown) => e)) as ApiError
    expect(error).toBeInstanceOf(ApiError)
    expect(error.code).toBe('HTTP_502')
    expect(error.message).toContain('bad gateway')
  })

  it('网络层失败抛 NetworkError 而不是 ApiError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    const error = (await request('/api/projects').catch((e: unknown) => e)) as Error
    expect(error).toBeInstanceOf(NetworkError)
    expect(error.message).toContain('无法连接后端')
  })

  it('AbortError 原样抛出，方便调用方忽略', async () => {
    const abort = new DOMException('aborted', 'AbortError')
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(abort))
    await expect(request('/api/projects')).rejects.toBe(abort)
  })

  it('errorMessage 优先展示后端 message', () => {
    expect(errorMessage(new ApiError(409, 'BUILD_ALREADY_RUNNING', '同项目已有构建在跑'))).toBe(
      '同项目已有构建在跑',
    )
    expect(errorMessage(new NetworkError('无法连接后端，请确认服务已启动'))).toBe(
      '无法连接后端，请确认服务已启动',
    )
    expect(errorMessage('oops')).toBe('未知错误')
  })
})
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- client`
Expected: FAIL，找不到 `./client`

- [ ] **Step 3: 写类型（共享契约投影）**

`web/src/api/types.ts`：

```ts
// 本文件是 docs/superpowers/plans/_shared-contract.md 的前端投影。
// 只声明字段，不改名、不改变语义、不新增后端字段。

export type BuildStatus = 'QUEUED' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'CANCELLED' | 'INTERRUPTED'

export type StageStatus =
  | 'PENDING'
  | 'RUNNING'
  | 'SUCCESS'
  | 'FAILED'
  | 'SKIPPED'
  | 'WARNING'
  | 'CANCELLED'

export type StageType = 'CLONE' | 'BUILD' | 'TAG' | 'IMAGE' | 'PUSH' | 'PREPARE' | 'DEPLOY'

export type TriggerType = 'MANUAL' | 'WEBHOOK'

export type ConfigFormat = 'ENV' | 'PROPERTIES' | 'YML' | 'CUSTOM'

export type ConfigAnchor = 'BUILD' | 'DEPLOY'

export type DockerfileMode = 'REPO' | 'OVERRIDE'

export type ComposeMode = 'REPO' | 'OVERRIDE'

export type CredentialType = 'SSH_KEY' | 'HTTPS_TOKEN'

// 顺序只用于占位补齐与展示；不得据此重排后端返回的数据
export const STAGE_ORDER: readonly StageType[] = [
  'CLONE',
  'BUILD',
  'TAG',
  'IMAGE',
  'PUSH',
  'PREPARE',
  'DEPLOY',
]

export const STAGE_LABEL: Record<StageType, string> = {
  CLONE: '拉代码',
  BUILD: 'Maven 打包',
  TAG: '打 tag',
  IMAGE: '构建镜像',
  PUSH: '推送镜像',
  PREPARE: '准备部署目录',
  DEPLOY: '启动容器',
}

export interface ApiErrorBody {
  status: number
  code: string
  message: string
}

export interface Page<T> {
  content: T[]
  totalElements: number
  totalPages: number
  number: number
  size: number
}

export interface Project {
  id: number
  name: string
  slug: string
  repoUrl: string
  gitCredentialId?: number | null
  defaultBranch?: string | null
  modulePath?: string | null
  buildCommand?: string | null
  jarGlob?: string | null
  tagPushEnabled?: boolean | null
  registryId?: number | null
  imageName?: string | null
  dockerfileMode?: DockerfileMode | null
  dockerfileContent?: string | null
  dockerfilePath?: string | null
  composeMode?: ComposeMode | null
  composeContent?: string | null
  composePath?: string | null
  deployEnabled?: boolean | null
  envName?: string | null
  createdAt?: string | null
  updatedAt?: string | null
}

export interface ProjectRequest {
  name: string
  repoUrl: string
  gitCredentialId?: number | null
  defaultBranch?: string | null
  modulePath?: string | null
  buildCommand?: string | null
  jarGlob?: string | null
  tagPushEnabled?: boolean | null
  registryId?: number | null
  imageName?: string | null
  dockerfileMode?: DockerfileMode | null
  dockerfileContent?: string | null
  dockerfilePath?: string | null
  composeMode?: ComposeMode | null
  composeContent?: string | null
  composePath?: string | null
  deployEnabled?: boolean | null
  envName?: string | null
}

export interface ResolvedProjectSettings {
  slug: string
  branch: string
  buildCommand: string
  jarGlob: string
  modulePath: string | null
  dockerfilePath: string
  composeFileName: string
  imageRepo: string
  tagPushEnabled: boolean
  deployEnabled: boolean
  envName: string
}

export interface PreviewVariable {
  key: string
  value: string | null
  secret: boolean
}

export interface PreviewFile {
  name: string
  format: ConfigFormat
  anchor: ConfigAnchor
  targetPath: string
  content: string
}

export interface PreviewResponse {
  slug: string
  settings: ResolvedProjectSettings
  variables: PreviewVariable[]
  files: PreviewFile[]
}

export interface ProjectVariable {
  key: string
  value: string | null
  isSecret: boolean
  hasValue: boolean
  remark: string | null
}

export interface VariableRequest {
  key: string
  value: string
  isSecret: boolean
  remark?: string | null
}

export interface ConfigOutput {
  id: number
  name: string
  format: ConfigFormat
  anchor: ConfigAnchor
  targetPath: string
  template: string | null
  enabled: boolean
  sort: number
}

export interface ConfigOutputRequest {
  name: string
  format: ConfigFormat
  anchor: ConfigAnchor
  targetPath: string
  template: string | null
  enabled: boolean
  sort: number
}

export interface StageResponse {
  stage: StageType
  status: StageStatus
  exitCode: number | null
  message: string | null
  startedAt: string | null
  finishedAt: string | null
}

export interface BuildResponse {
  id: number
  projectId: number
  projectSlug: string
  buildNo: number
  status: BuildStatus
  triggerType: TriggerType
  triggerBy: string | null
  branch: string | null
  commitSha: string | null
  commitSubject: string | null
  pomVersion: string | null
  tagName: string | null
  imageRef: string | null
  currentStage: StageType | null
  errorStage: StageType | null
  errorMessage: string | null
  logPath: string | null
  startedAt: string | null
  finishedAt: string | null
  durationMs: number | null
  stages: StageResponse[]
}

export interface BuildCreateRequest {
  branch?: string | null
  commit?: string | null
  tagPush?: boolean | null
}

export interface RetagResponse {
  tag: string
  status: string
  message: string | null
}

export interface DeployRecordResponse {
  id: number
  projectId: number
  buildId: number
  imageRef: string
  status: string
  message: string | null
  createdAt: string
}

export interface Credential {
  id: number
  name: string
  type: CredentialType
  username: string | null
  hasSecret: boolean
}

export interface CredentialRequest {
  name: string
  type: CredentialType
  username?: string | null
  secret: string
}

export interface Registry {
  id: number
  name: string
  host: string
  namespace: string | null
  username: string
  hasPassword: boolean
}

export interface RegistryRequest {
  name: string
  host: string
  namespace?: string | null
  username: string
  password: string
}

export interface LogEventPayload {
  offset: number
  lines: string[]
}

export interface StageEventPayload {
  stage: StageType
  status: StageStatus
  message: string | null
}

export interface StatusEventPayload {
  status: BuildStatus
}
```

- [ ] **Step 4: 写客户端与端点**

`web/src/api/client.ts`：

```ts
import type { ApiErrorBody } from './types'

export class ApiError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

export class NetworkError extends Error {
  constructor(message: string, readonly cause?: unknown) {
    super(message)
    this.name = 'NetworkError'
  }
}

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  body?: unknown
  signal?: AbortSignal
}

// 开发态为空串：请求 /api/...，由 Vite proxy 转给 8080。
// 生产态同源，nginx 与 Spring 都挂在同一个域名下。
const BASE = import.meta.env.VITE_API_BASE ?? ''

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, signal } = options

  let response: Response
  try {
    response = await fetch(BASE + path, {
      method,
      signal,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error
    }
    throw new NetworkError('无法连接后端，请确认服务已启动', error)
  }

  if (response.status === 204) {
    return undefined as T
  }

  const text = await response.text()
  if (!response.ok) {
    throw toApiError(response.status, text)
  }
  return text ? (JSON.parse(text) as T) : (undefined as T)
}

function toApiError(status: number, text: string): ApiError {
  if (text) {
    try {
      const parsed = JSON.parse(text) as Partial<ApiErrorBody>
      if (typeof parsed.code === 'string') {
        return new ApiError(status, parsed.code, parsed.message ?? '')
      }
    } catch {
      // 非 JSON 错误体（nginx 502 页面、代理超时等）走下面的兜底
    }
    return new ApiError(status, `HTTP_${status}`, text.slice(0, 500))
  }
  return new ApiError(status, `HTTP_${status}`, `请求失败（HTTP ${status}）`)
}

export function errorMessage(error: unknown): string {
  if (error instanceof ApiError || error instanceof NetworkError) {
    return error.message || error.name
  }
  if (error instanceof Error) {
    return error.message
  }
  return '未知错误'
}
```

`web/src/api/endpoints.ts`：

```ts
import { request } from './client'
import type {
  BuildCreateRequest,
  BuildResponse,
  ConfigOutput,
  ConfigOutputRequest,
  Credential,
  CredentialRequest,
  DeployRecordResponse,
  Page,
  PreviewResponse,
  Project,
  ProjectRequest,
  ProjectVariable,
  Registry,
  RegistryRequest,
  RetagResponse,
  StageResponse,
  VariableRequest,
} from './types'

export const api = {
  projects: {
    list: () => request<Project[]>('/api/projects'),
    get: (id: number) => request<Project>(`/api/projects/${id}`),
    create: (body: ProjectRequest) => request<Project>('/api/projects', { method: 'POST', body }),
    update: (id: number, body: ProjectRequest) =>
      request<Project>(`/api/projects/${id}`, { method: 'PUT', body }),
    remove: (id: number) => request<void>(`/api/projects/${id}`, { method: 'DELETE' }),
    preview: (id: number) => request<PreviewResponse>(`/api/projects/${id}/preview`),
    startBuild: (id: number, body: BuildCreateRequest = {}) =>
      request<BuildResponse>(`/api/projects/${id}/builds`, { method: 'POST', body }),
    deploys: (id: number) => request<DeployRecordResponse[]>(`/api/projects/${id}/deploys`),
    redeploy: (id: number, buildId: number) =>
      request<DeployRecordResponse>(`/api/projects/${id}/deploys`, {
        method: 'POST',
        body: { buildId },
      }),
  },
  variables: {
    list: (projectId: number) =>
      request<ProjectVariable[]>(`/api/projects/${projectId}/variables`),
    upsert: (projectId: number, body: VariableRequest) =>
      request<ProjectVariable>(`/api/projects/${projectId}/variables`, { method: 'POST', body }),
    remove: (projectId: number, key: string) =>
      request<void>(`/api/projects/${projectId}/variables/${encodeURIComponent(key)}`, {
        method: 'DELETE',
      }),
  },
  configOutputs: {
    list: (projectId: number) =>
      request<ConfigOutput[]>(`/api/projects/${projectId}/config-outputs`),
    create: (projectId: number, body: ConfigOutputRequest) =>
      request<ConfigOutput>(`/api/projects/${projectId}/config-outputs`, { method: 'POST', body }),
    update: (projectId: number, id: number, body: ConfigOutputRequest) =>
      request<ConfigOutput>(`/api/projects/${projectId}/config-outputs/${id}`, {
        method: 'PUT',
        body,
      }),
    remove: (projectId: number, id: number) =>
      request<void>(`/api/projects/${projectId}/config-outputs/${id}`, { method: 'DELETE' }),
  },
  builds: {
    list: (projectId: number, page = 0, size = 20) =>
      request<Page<BuildResponse>>(`/api/builds?projectId=${projectId}&page=${page}&size=${size}`),
    get: (id: number) => request<BuildResponse>(`/api/builds/${id}`),
    stages: (id: number) => request<StageResponse[]>(`/api/builds/${id}/stages`),
    cancel: (id: number) => request<void>(`/api/builds/${id}/cancel`, { method: 'POST' }),
    retag: (id: number) => request<RetagResponse>(`/api/builds/${id}/retag`, { method: 'POST' }),
    logUrl: (id: number) => `/api/builds/${id}/log`,
    streamUrl: (id: number, offset: number) => `/api/builds/${id}/stream?offset=${offset}`,
  },
  credentials: {
    list: () => request<Credential[]>('/api/credentials'),
    create: (body: CredentialRequest) =>
      request<Credential>('/api/credentials', { method: 'POST', body }),
    remove: (id: number) => request<void>(`/api/credentials/${id}`, { method: 'DELETE' }),
  },
  registries: {
    list: () => request<Registry[]>('/api/registries'),
    create: (body: RegistryRequest) =>
      request<Registry>('/api/registries', { method: 'POST', body }),
    remove: (id: number) => request<void>(`/api/registries/${id}`, { method: 'DELETE' }),
  },
}
```

- [ ] **Step 5: 运行确认通过**

Run: `cd web && npm test -- client`
Expected: PASS（7 个用例）

- [ ] **Step 6: Commit**

```bash
git add web/src/api
git commit -m "feat: 前端 API 客户端与共享契约类型"
```

---

### Task 3: UI 原语、项目列表页、全局设置页

**Files:**
- Create: `web/src/lib/format.ts`
- Create: `web/src/hooks/useAsync.ts`
- Create: `web/src/components/ui/Button.tsx`
- Create: `web/src/components/ui/Input.tsx`
- Create: `web/src/components/ui/Field.tsx`
- Create: `web/src/components/ui/Dialog.tsx`
- Create: `web/src/components/ui/Card.tsx`
- Create: `web/src/components/ui/Badge.tsx`
- Create: `web/src/components/ui/Spinner.tsx`
- Create: `web/src/components/ui/EmptyState.tsx`
- Create: `web/src/components/build/StatusBadge.tsx`
- Create: `web/src/components/projects/ProjectCard.tsx`
- Create: `web/src/components/projects/NewProjectDialog.tsx`
- Create: `web/src/pages/ProjectsPage.tsx`
- Create: `web/src/pages/GlobalSettingsPage.tsx`
- Modify: `web/src/App.tsx`（替换两条占位路由）
- Test: `web/src/components/projects/ProjectsPage.test.tsx`

**Interfaces:**
- Consumes: `api.projects.list`、`api.builds.list`、`api.projects.deploys`、`api.credentials.*`、`api.registries.*`
- Produces:
  - `useAsync<T>(load: () => Promise<T>, deps: unknown[]) : { data: T | null; loading: boolean; error: unknown; reload(): void }`
  - `ProjectCard({ project, latest, lastDeploy })`
  - `ProjectSummary { project, latest, lastDeploy }`、`loadProjectSummaries(): Promise<ProjectSummary[]>`
  - `StatusBadge({ status })`（构建与阶段共用）
  - `ProjectsPage({ load? })`（数据加载函数可注入，测试不需要 msw）

- [ ] **Step 1: 写失败的项目卡片测试**

`web/src/components/projects/ProjectsPage.test.tsx`：

```tsx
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
```

（`NotFoundPage` 的测试已在 T1 覆盖，这里只测卡片与对话框，不测提交，避免把 `api` 的 mock 铺进组件测试。）

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- ProjectsPage`
Expected: FAIL，找不到 `../../pages/ProjectsPage`

- [ ] **Step 3: 写格式化、`useAsync` 与 UI 原语**

`web/src/lib/format.ts`：

```ts
// 后端返回 LocalDateTime（无时区）。这里按字符串切片展示，不做 new Date() 换算，
// 避免浏览器时区与服务器（Asia/Shanghai）不一致导致"部署时间差 8 小时"。
export function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '—'
  }
  const matched = value.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})/)
  if (!matched) {
    return value
  }
  return `${matched[1]}-${matched[2]}-${matched[3]} ${matched[4]}:${matched[5]}`
}

export function formatDuration(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || Number.isNaN(ms)) {
    return '—'
  }
  const seconds = Math.max(0, Math.round(ms / 1000))
  if (seconds < 60) {
    return `${seconds}s`
  }
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) {
    const rest = seconds % 60
    return rest ? `${minutes}m ${rest}s` : `${minutes}m`
  }
  return `${Math.floor(minutes / 60)}h ${minutes % 60}m`
}

export function formatStageDuration(start: string | null, end: string | null): string {
  if (!start) {
    return '—'
  }
  if (!end) {
    return '进行中'
  }
  const startAt = new Date(start).getTime()
  const endAt = new Date(end).getTime()
  return formatDuration(endAt - startAt)
}
```

`web/src/hooks/useAsync.ts`：

```ts
import { useEffect, useRef, useState } from 'react'

export interface AsyncResult<T> {
  data: T | null
  loading: boolean
  error: unknown
  reload: () => void
}

// 不引入 React Query：本应用的数据获取都是"进入页面拉一次 + 操作后 reload"，
// 没有跨页面缓存、没有乐观更新、没有并发去重需求。SSE 的增量也不归任何缓存库管。
export function useAsync<T>(load: () => Promise<T>, deps: unknown[]): AsyncResult<T> {
  const loadRef = useRef(load)
  loadRef.current = load

  const [data, setData] = useState<T | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<unknown>(null)
  const [tick, setTick] = useState(0)

  useEffect(() => {
    let cancelled = false
    setLoading(true)
    setError(null)
    loadRef
      .current()
      .then((value) => {
        if (!cancelled) {
          setData(value)
          setLoading(false)
        }
      })
      .catch((reason: unknown) => {
        if (!cancelled) {
          setError(reason)
          setLoading(false)
        }
      })
    return () => {
      cancelled = true
    }
    // deps 由调用方给出；loadRef 保证回调最新但不触发重跑
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick])

  return { data, loading, error, reload: () => setTick((value) => value + 1) }
}
```

`web/src/components/ui/Button.tsx`：

```tsx
import type { ButtonHTMLAttributes } from 'react'
import { cn } from '../../lib/cn'

type Variant = 'primary' | 'secondary' | 'ghost' | 'danger'

const VARIANTS: Record<Variant, string> = {
  primary: 'bg-sky-600 text-white hover:bg-sky-500 disabled:bg-sky-900',
  secondary: 'border border-slate-700 bg-slate-800 text-slate-200 hover:bg-slate-700',
  ghost: 'text-slate-400 hover:bg-slate-800 hover:text-slate-200',
  danger: 'border border-rose-900 bg-rose-950 text-rose-300 hover:bg-rose-900',
}

export function Button({
  variant = 'secondary',
  className,
  ...rest
}: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant }) {
  return (
    <button
      className={cn(
        'inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-sm font-medium transition-colors disabled:cursor-not-allowed disabled:opacity-60',
        VARIANTS[variant],
        className,
      )}
      {...rest}
    />
  )
}
```

`web/src/components/ui/Input.tsx`：

```tsx
import type { InputHTMLAttributes, SelectHTMLAttributes, TextareaHTMLAttributes } from 'react'
import { cn } from '../../lib/cn'

const BASE =
  'w-full rounded-md border border-slate-700 bg-slate-900 px-3 py-1.5 text-sm text-slate-100 outline-none ' +
  'placeholder:text-slate-600 focus:border-sky-500 focus:ring-1 focus:ring-sky-500/40 disabled:opacity-60'

export function Input({ className, ...rest }: InputHTMLAttributes<HTMLInputElement>) {
  return <input className={cn(BASE, className)} {...rest} />
}

export function Textarea({ className, ...rest }: TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea className={cn(BASE, 'resize-y font-mono text-xs leading-5', className)} {...rest} />
}

export function Select({ className, ...rest }: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select className={cn(BASE, 'pr-8', className)} {...rest} />
}
```

`web/src/components/ui/Field.tsx`：

```tsx
import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export function Field({
  label,
  htmlFor,
  hint,
  required,
  children,
  className,
}: {
  label: string
  htmlFor: string
  hint?: ReactNode
  required?: boolean
  children: ReactNode
  className?: string
}) {
  return (
    <div className={cn('min-w-0', className)}>
      <label htmlFor={htmlFor} className="mb-1 block text-xs font-medium text-slate-400">
        {label}
        {required ? <span className="ml-0.5 text-rose-400">*</span> : null}
      </label>
      {children}
      {hint ? <p className="mt-1 text-[11px] leading-4 text-slate-500">{hint}</p> : null}
    </div>
  )
}
```

`web/src/components/ui/Dialog.tsx`：

```tsx
import { X } from 'lucide-react'
import { type ReactNode, useEffect } from 'react'
import { Button } from './Button'

export function Dialog({
  open,
  title,
  onClose,
  children,
  footer,
  widthClass = 'max-w-lg',
}: {
  open: boolean
  title: string
  onClose: () => void
  children: ReactNode
  footer?: ReactNode
  widthClass?: string
}) {
  useEffect(() => {
    if (!open) {
      return
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        onClose()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [open, onClose])

  if (!open) {
    return null
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/70 p-4"
      onClick={onClose}
      role="presentation"
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        className={`w-full ${widthClass} rounded-xl border border-slate-800 bg-slate-900 shadow-2xl`}
        onClick={(event) => event.stopPropagation()}
      >
        <div className="flex items-center justify-between border-b border-slate-800 px-4 py-3">
          <h2 className="text-sm font-semibold text-slate-100">{title}</h2>
          <Button variant="ghost" onClick={onClose} aria-label="关闭">
            <X className="h-4 w-4" />
          </Button>
        </div>
        <div className="p-4">{children}</div>
        {footer ? (
          <div className="flex justify-end gap-2 border-t border-slate-800 px-4 py-3">{footer}</div>
        ) : null}
      </div>
    </div>
  )
}
```

`web/src/components/ui/Card.tsx`：

```tsx
import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export function Card({
  title,
  description,
  actions,
  children,
  className,
}: {
  title?: string
  description?: ReactNode
  actions?: ReactNode
  children: ReactNode
  className?: string
}) {
  return (
    <section className={cn('rounded-xl border border-slate-800 bg-slate-900/40', className)}>
      {title || actions ? (
        <header className="flex items-start gap-4 border-b border-slate-800 px-4 py-3">
          <div className="min-w-0">
            {title ? <h2 className="text-sm font-semibold text-slate-100">{title}</h2> : null}
            {description ? <p className="mt-0.5 text-xs text-slate-500">{description}</p> : null}
          </div>
          {actions ? <div className="ml-auto flex shrink-0 gap-2">{actions}</div> : null}
        </header>
      ) : null}
      <div className="p-4">{children}</div>
    </section>
  )
}
```

`web/src/components/ui/Badge.tsx`：

```tsx
import type { ReactNode } from 'react'
import { cn } from '../../lib/cn'

export type Tone = 'neutral' | 'info' | 'success' | 'warning' | 'danger' | 'muted'

const TONES: Record<Tone, string> = {
  neutral: 'border-slate-700 bg-slate-800 text-slate-300',
  info: 'border-sky-800 bg-sky-950 text-sky-300',
  success: 'border-emerald-800 bg-emerald-950 text-emerald-300',
  warning: 'border-amber-800 bg-amber-950 text-amber-300',
  danger: 'border-rose-800 bg-rose-950 text-rose-300',
  muted: 'border-slate-800 bg-slate-900 text-slate-500',
}

export function Badge({
  tone = 'neutral',
  children,
  className,
}: {
  tone?: Tone
  children: ReactNode
  className?: string
}) {
  return (
    <span
      className={cn(
        'inline-flex items-center rounded border px-1.5 py-0.5 text-[11px] font-medium leading-4',
        TONES[tone],
        className,
      )}
    >
      {children}
    </span>
  )
}
```

`web/src/components/ui/Spinner.tsx`：

```tsx
export function Spinner({ label = '加载中' }: { label?: string }) {
  return (
    <div className="flex items-center gap-2 py-6 text-sm text-slate-500">
      <span className="h-3 w-3 animate-spin rounded-full border-2 border-slate-600 border-t-sky-400" />
      {label}
    </div>
  )
}
```

`web/src/components/ui/EmptyState.tsx`：

```tsx
import type { ReactNode } from 'react'

export function EmptyState({ title, hint, action }: { title: string; hint?: ReactNode; action?: ReactNode }) {
  return (
    <div className="flex flex-col items-center gap-2 py-10 text-center">
      <p className="text-sm text-slate-400">{title}</p>
      {hint ? <p className="text-xs text-slate-600">{hint}</p> : null}
      {action}
    </div>
  )
}
```

`web/src/components/build/StatusBadge.tsx`：

```tsx
import type { BuildStatus, StageStatus } from '../../api/types'
import { Badge, type Tone } from '../ui/Badge'

const BUILD: Record<BuildStatus, { label: string; tone: Tone }> = {
  QUEUED: { label: '排队中', tone: 'muted' },
  RUNNING: { label: '运行中', tone: 'info' },
  SUCCESS: { label: '成功', tone: 'success' },
  FAILED: { label: '失败', tone: 'danger' },
  CANCELLED: { label: '已取消', tone: 'neutral' },
  INTERRUPTED: { label: '已中断', tone: 'warning' },
}

const STAGE: Record<StageStatus, { label: string; tone: Tone }> = {
  PENDING: { label: '待执行', tone: 'muted' },
  RUNNING: { label: '运行中', tone: 'info' },
  SUCCESS: { label: '成功', tone: 'success' },
  FAILED: { label: '失败', tone: 'danger' },
  SKIPPED: { label: '已跳过', tone: 'neutral' },
  WARNING: { label: '告警', tone: 'warning' },
  CANCELLED: { label: '已取消', tone: 'neutral' },
}

export function StatusBadge({ status }: { status: BuildStatus | StageStatus }) {
  const entry = (status in BUILD ? BUILD[status as BuildStatus] : STAGE[status as StageStatus]) ?? {
    label: status,
    tone: 'neutral' as Tone,
  }
  return <Badge tone={entry.tone}>{entry.label}</Badge>
}
```

- [ ] **Step 4: 写项目卡片、对话框与列表页**

`web/src/components/projects/ProjectCard.tsx`：

```tsx
import { ArrowRight, GitBranch, Image as ImageIcon } from 'lucide-react'
import { Link } from 'react-router-dom'
import type { BuildResponse, DeployRecordResponse, Project } from '../../api/types'
import { formatDateTime } from '../../lib/format'
import { StatusBadge } from '../build/StatusBadge'

export function ProjectCard({
  project,
  latest,
  lastDeploy,
}: {
  project: Project
  latest: BuildResponse | null
  lastDeploy: DeployRecordResponse | null
}) {
  return (
    <Link
      to={`/projects/${project.id}/builds`}
      className="group flex flex-col gap-3 rounded-xl border border-slate-800 bg-slate-900/40 p-4 transition-colors hover:border-slate-700 hover:bg-slate-900"
    >
      <div className="flex items-start gap-2">
        <div className="min-w-0">
          <h3 className="truncate text-sm font-semibold text-slate-100">{project.name}</h3>
          <p className="truncate font-mono text-[11px] text-slate-500">{project.slug}</p>
        </div>
        <ArrowRight className="ml-auto h-4 w-4 shrink-0 text-slate-700 group-hover:text-slate-400" />
      </div>

      <div className="flex items-center gap-2 text-xs text-slate-400">
        {latest ? (
          <>
            <StatusBadge status={latest.status} />
            <span className="font-mono text-slate-300">#{latest.buildNo}</span>
            <span className="truncate text-slate-500">{formatDateTime(latest.startedAt)}</span>
          </>
        ) : (
          <span className="text-slate-600">还没有构建</span>
        )}
      </div>

      <div className="space-y-1 text-xs text-slate-500">
        <p className="flex items-center gap-1.5">
          <ImageIcon className="h-3.5 w-3.5" />
          <span className="truncate font-mono">{latest?.tagName ?? '—'}</span>
        </p>
        <p className="flex items-center gap-1.5">
          <GitBranch className="h-3.5 w-3.5" />
          <span className="truncate">{lastDeploy ? `最后部署 ${formatDateTime(lastDeploy.createdAt)}` : '未部署过'}</span>
        </p>
      </div>
    </Link>
  )
}
```

注意：卡片第 3 个用例断言 `v1.2.0-261201-01`（`tagName`）与 `2026-12-01 09:12`（部署时间），两者都在上面的 JSX 里。

`web/src/components/projects/NewProjectDialog.tsx`：

```tsx
import { type FormEvent, useState } from 'react'
import { api } from '../../api/endpoints'
import { errorMessage } from '../../api/client'
import type { Project } from '../../api/types'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Field } from '../ui/Field'
import { Input } from '../ui/Input'

export function NewProjectDialog({
  open,
  onClose,
  onCreated,
}: {
  open: boolean
  onClose: () => void
  onCreated: (project: Project) => void
}) {
  const [name, setName] = useState('')
  const [repoUrl, setRepoUrl] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const created = await api.projects.create({ name: name.trim(), repoUrl: repoUrl.trim() })
      setName('')
      setRepoUrl('')
      onCreated(created)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open={open}
      title="新建项目"
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose} type="button">
            取消
          </Button>
          <Button variant="primary" type="submit" form="new-project-form" disabled={busy}>
            创建
          </Button>
        </>
      }
    >
      <form id="new-project-form" className="space-y-4" onSubmit={submit}>
        <Field label="项目名称" htmlFor="new-name" required hint="slug 由名称自动生成，可重复时自动加后缀">
          <Input
            id="new-name"
            value={name}
            onChange={(event) => setName(event.target.value)}
            placeholder="订单服务"
            required
            maxLength={100}
          />
        </Field>
        <Field label="仓库地址" htmlFor="new-repo" required>
          <Input
            id="new-repo"
            value={repoUrl}
            onChange={(event) => setRepoUrl(event.target.value)}
            placeholder="https://git.example.com/team/app.git"
            required
            maxLength={500}
          />
        </Field>
        {error ? <p className="text-xs text-rose-400">{error}</p> : null}
        <p className="text-[11px] leading-4 text-slate-500">
          其余字段全部留空即用约定，创建后可在「设置」里覆盖。
        </p>
      </form>
    </Dialog>
  )
}
```

`web/src/pages/ProjectsPage.tsx`：

```tsx
import { Plus } from 'lucide-react'
import { useState } from 'react'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { BuildResponse, DeployRecordResponse, Project } from '../api/types'
import { NewProjectDialog } from '../components/projects/NewProjectDialog'
import { ProjectCard } from '../components/projects/ProjectCard'
import { Button } from '../components/ui/Button'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'

export interface ProjectSummary {
  project: Project
  latest: BuildResponse | null
  lastDeploy: DeployRecordResponse | null
}

export async function loadProjectSummaries(): Promise<ProjectSummary[]> {
  const projects = await api.projects.list()
  return Promise.all(
    projects.map(async (project) => {
      // 列表接口只给最近一页；契约未规定 deploys 排序，按 createdAt 倒序兜底
      const [builds, deploys] = await Promise.all([
        api.builds.list(project.id, 0, 1),
        api.projects.deploys(project.id),
      ])
      const lastDeploy =
        [...deploys].sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0] ?? null
      return { project, latest: builds.content[0] ?? null, lastDeploy }
    }),
  )
}

export function ProjectsPage({
  load = loadProjectSummaries,
}: {
  load?: () => Promise<ProjectSummary[]>
}) {
  const { data, loading, error, reload } = useAsync(load, [])
  const [creating, setCreating] = useState(false)

  return (
    <div className="space-y-6">
      <div className="flex items-end gap-4">
        <div>
          <h1 className="text-lg font-semibold text-slate-100">项目</h1>
          <p className="mt-0.5 text-xs text-slate-500">
            固定 7 阶段流水线：拉代码 → 打包 → 打 tag → 构建镜像 → 推送 → 准备部署 → 启动容器
          </p>
        </div>
        <Button variant="primary" className="ml-auto" onClick={() => setCreating(true)}>
          <Plus className="h-4 w-4" />
          新建项目
        </Button>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}
      {!loading && !error && data && data.length === 0 ? (
        <EmptyState
          title="还没有项目"
          hint="先创建一个项目，填仓库地址即可；其余配置全部走约定。"
          action={
            <Button variant="primary" onClick={() => setCreating(true)}>
              新建项目
            </Button>
          }
        />
      ) : null}

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
        {data?.map((summary) => (
          <ProjectCard
            key={summary.project.id}
            project={summary.project}
            latest={summary.latest}
            lastDeploy={summary.lastDeploy}
          />
        ))}
      </div>

      <NewProjectDialog
        open={creating}
        onClose={() => setCreating(false)}
        onCreated={() => {
          setCreating(false)
          reload()
        }}
      />
    </div>
  )
}
```

- [ ] **Step 5: 写全局设置页（凭证 / 镜像仓库）**

`web/src/pages/GlobalSettingsPage.tsx`：

```tsx
import { type FormEvent, useState } from 'react'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { CredentialType } from '../api/types'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Field } from '../components/ui/Field'
import { Input, Select } from '../components/ui/Input'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'

export function GlobalSettingsPage() {
  const credentials = useAsync(() => api.credentials.list(), [])
  const registries = useAsync(() => api.registries.list(), [])

  const [credName, setCredName] = useState('')
  const [credType, setCredType] = useState<CredentialType>('SSH_KEY')
  const [credUser, setCredUser] = useState('')
  const [credSecret, setCredSecret] = useState('')

  const [regName, setRegName] = useState('')
  const [regHost, setRegHost] = useState('')
  const [regNamespace, setRegNamespace] = useState('')
  const [regUser, setRegUser] = useState('')
  const [regPassword, setRegPassword] = useState('')
  const [error, setError] = useState<string | null>(null)

  const createCredential = async (event: FormEvent) => {
    event.preventDefault()
    setError(null)
    try {
      await api.credentials.create({
        name: credName.trim(),
        type: credType,
        username: credUser.trim() || null,
        secret: credSecret,
      })
      setCredName('')
      setCredUser('')
      setCredSecret('')
      credentials.reload()
    } catch (reason) {
      setError(errorMessage(reason))
    }
  }

  const createRegistry = async (event: FormEvent) => {
    event.preventDefault()
    setError(null)
    try {
      await api.registries.create({
        name: regName.trim(),
        host: regHost.trim(),
        namespace: regNamespace.trim() || null,
        username: regUser.trim(),
        password: regPassword,
      })
      setRegName('')
      setRegHost('')
      setRegNamespace('')
      setRegUser('')
      setRegPassword('')
      registries.reload()
    } catch (reason) {
      setError(errorMessage(reason))
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-lg font-semibold text-slate-100">全局设置</h1>
        <p className="mt-0.5 text-xs text-slate-500">
          Git 凭证与镜像仓库。敏感值加密入库，接口只回 <code>hasSecret</code> / <code>hasPassword</code>。
        </p>
      </div>

      {error ? <p className="text-sm text-rose-400">{error}</p> : null}

      <Card title="Git 凭证" description="公开仓库可以不建凭证；HTTPS 令牌与 SSH key 都会被加密存储">
        <form className="grid gap-3 md:grid-cols-5" onSubmit={createCredential}>
          <Field label="名称" htmlFor="cred-name">
            <Input id="cred-name" value={credName} onChange={(e) => setCredName(e.target.value)} required />
          </Field>
          <Field label="类型" htmlFor="cred-type">
            <Select
              id="cred-type"
              value={credType}
              onChange={(e) => setCredType(e.target.value as CredentialType)}
            >
              <option value="SSH_KEY">SSH_KEY（推荐）</option>
              <option value="HTTPS_TOKEN">HTTPS_TOKEN</option>
            </Select>
          </Field>
          <Field label="用户名" htmlFor="cred-user" hint="HTTPS 令牌必填">
            <Input id="cred-user" value={credUser} onChange={(e) => setCredUser(e.target.value)} />
          </Field>
          <Field label="密钥" htmlFor="cred-secret" required hint="提交后不再返回">
            <Input
              id="cred-secret"
              type="password"
              value={credSecret}
              onChange={(e) => setCredSecret(e.target.value)}
              required
            />
          </Field>
          <div className="flex items-end">
            <Button variant="primary" type="submit">
              保存凭证
            </Button>
          </div>
        </form>

        {credentials.loading ? <Spinner /> : null}
        <table className="mt-4 w-full text-left text-xs">
          <thead className="text-slate-500">
            <tr>
              <th className="py-1 font-medium">名称</th>
              <th className="py-1 font-medium">类型</th>
              <th className="py-1 font-medium">用户名</th>
              <th className="py-1 font-medium">已存密钥</th>
            </tr>
          </thead>
          <tbody className="text-slate-300">
            {credentials.data?.map((credential) => (
              <tr key={credential.id} className="border-t border-slate-800">
                <td className="py-1.5">{credential.name}</td>
                <td className="py-1.5 font-mono text-[11px]">{credential.type}</td>
                <td className="py-1.5">{credential.username ?? '—'}</td>
                <td className="py-1.5">{credential.hasSecret ? '是' : '否'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>

      <Card title="镜像仓库" description="留空的项目不推送镜像，镜像 tag 只留在本机">
        <form className="grid gap-3 md:grid-cols-6" onSubmit={createRegistry}>
          <Field label="名称" htmlFor="reg-name">
            <Input id="reg-name" value={regName} onChange={(e) => setRegName(e.target.value)} required />
          </Field>
          <Field label="Host" htmlFor="reg-host">
            <Input
              id="reg-host"
              value={regHost}
              onChange={(e) => setRegHost(e.target.value)}
              placeholder="registry.example.com"
              required
            />
          </Field>
          <Field label="命名空间" htmlFor="reg-namespace" hint="留空用项目 slug">
            <Input id="reg-namespace" value={regNamespace} onChange={(e) => setRegNamespace(e.target.value)} />
          </Field>
          <Field label="用户名" htmlFor="reg-user">
            <Input id="reg-user" value={regUser} onChange={(e) => setRegUser(e.target.value)} required />
          </Field>
          <Field label="密码" htmlFor="reg-password" hint="提交后不再返回">
            <Input
              id="reg-password"
              type="password"
              value={regPassword}
              onChange={(e) => setRegPassword(e.target.value)}
              required
            />
          </Field>
          <div className="flex items-end">
            <Button variant="primary" type="submit">
              保存仓库
            </Button>
          </div>
        </form>

        {registries.loading ? <Spinner /> : null}
        <table className="mt-4 w-full text-left text-xs">
          <thead className="text-slate-500">
            <tr>
              <th className="py-1 font-medium">名称</th>
              <th className="py-1 font-medium">Host</th>
              <th className="py-1 font-medium">命名空间</th>
              <th className="py-1 font-medium">镜像地址示例</th>
            </tr>
          </thead>
          <tbody className="text-slate-300">
            {registries.data?.map((registry) => (
              <tr key={registry.id} className="border-t border-slate-800">
                <td className="py-1.5">{registry.name}</td>
                <td className="py-1.5 font-mono text-[11px]">{registry.host}</td>
                <td className="py-1.5">{registry.namespace ?? '—'}</td>
                <td className="py-1.5 font-mono text-[11px] text-slate-500">
                  {`${registry.host}/${registry.namespace ?? '{project}'}/{image}:{tag}`}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>

      <p className="text-[11px] text-slate-600">并发数、日志与工作区保留策略见 M3 的全局配置，本页不提供编辑。</p>
    </div>
  )
}
```

- [ ] **Step 6: 接路由**

`web/src/App.tsx` 增加两条真实路由（删掉对应占位）：

```tsx
<Route path="/projects" element={<ProjectsPage />} />
<Route path="/settings" element={<GlobalSettingsPage />} />
```

并补导入：

```tsx
import { GlobalSettingsPage } from './pages/GlobalSettingsPage'
import { ProjectsPage } from './pages/ProjectsPage'
```

此时 `web/src/pages/ComingSoonPage.tsx` 已无引用，但**先别删**：删除与路由重构分开，Task 8 统一清理并跑一次 `npm run build` 兜底，避免把"路由接错"和"删错文件"混在一起排查。

- [ ] **Step 7: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（T1 的 3 个 + 本任务 3 个）

- [ ] **Step 8: Commit**

```bash
git add web/src
git commit -m "feat: 项目列表卡片、新建项目与全局设置页"
```

---

### Task 4: 项目设置页与约定 placeholder

**Files:**
- Create: `web/src/lib/conventions.ts`
- Create: `web/src/components/settings/form.ts`
- Create: `web/src/components/settings/SettingsForm.tsx`
- Create: `web/src/pages/ProjectLayout.tsx`
- Create: `web/src/pages/ProjectSettingsPage.tsx`
- Modify: `web/src/App.tsx`（新增嵌套路由）
- Test: `web/src/components/settings/SettingsForm.test.tsx`

**Interfaces:**
- Consumes: `Project`、`ProjectRequest`、`api.projects.get/update`、`api.credentials.list`、`api.registries.list`
- Produces:
  - `CONVENTIONS`（placeholder 文案，逐条对应 `AGENTS.md` 约定表）
  - `SettingsFormState`、`toFormState(Project)`、`toRequest(SettingsFormState)`
  - `SettingsForm({ project, credentials, registries, submitting, error, onSubmit })`
  - `ProjectLayout`（Tab 容器 + `<Outlet/>`）

- [ ] **Step 1: 写失败的 placeholder / null 提交测试**

`web/src/components/settings/SettingsForm.test.tsx`：

```tsx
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
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- SettingsForm`
Expected: FAIL，找不到 `./SettingsForm`

- [ ] **Step 3: 写约定文案与表单转换（纯函数）**

`web/src/lib/conventions.ts`：

```ts
// 每一行对应 AGENTS.md「默认约定」表的一行。placeholder 只做提示，
// 真正生效的是后端 ProjectSettingsResolver；这里多一个字都算 bug。
export const CONVENTIONS = {
  branch: 'main',
  branchHint: '仓库没有 main 时回退 master',
  buildCommand: 'mvn -B -DskipTests clean package',
  buildCommandHint: '多模块自动追加 -pl <module> -am；实际执行追加 -Dfile.encoding=UTF-8',
  jarGlob: 'target/*.jar',
  jarGlobHint: '排除 *-sources.jar、*-javadoc.jar、*.original',
  imageName: '{project}',
  imageRepo: '{registry}/{project}:{tag}',
  imageRepoHint: '无 registry 时为 {project}:{tag}',
  dockerfilePath: 'Dockerfile',
  composeSearchOrder: 'docker-compose.yml → compose.yml → docker-compose.yaml',
  composePath: 'docker-compose.yml',
  deployCommand: 'docker compose -p {project} up -d --remove-orphans',
  envName: 'prod',
} as const
```

`web/src/components/settings/form.ts`：

```ts
import type { ComposeMode, DockerfileMode, Project, ProjectRequest } from '../../api/types'

export type TriState = '' | 'true' | 'false'

export interface SettingsFormState {
  name: string
  repoUrl: string
  gitCredentialId: string
  defaultBranch: string
  modulePath: string
  buildCommand: string
  jarGlob: string
  registryId: string
  imageName: string
  tagPushEnabled: TriState
  dockerfileMode: '' | DockerfileMode
  dockerfilePath: string
  dockerfileContent: string
  composeMode: '' | ComposeMode
  composePath: string
  composeContent: string
  deployEnabled: TriState
  envName: string
}

export function toFormState(project: Project): SettingsFormState {
  const tri = (value: boolean | null | undefined): TriState =>
    value === null || value === undefined ? '' : value ? 'true' : 'false'

  return {
    name: project.name,
    repoUrl: project.repoUrl,
    gitCredentialId: project.gitCredentialId ? String(project.gitCredentialId) : '',
    defaultBranch: project.defaultBranch ?? '',
    modulePath: project.modulePath ?? '',
    buildCommand: project.buildCommand ?? '',
    jarGlob: project.jarGlob ?? '',
    registryId: project.registryId ? String(project.registryId) : '',
    imageName: project.imageName ?? '',
    tagPushEnabled: tri(project.tagPushEnabled),
    dockerfileMode: project.dockerfileMode ?? '',
    dockerfilePath: project.dockerfilePath ?? '',
    dockerfileContent: project.dockerfileContent ?? '',
    composeMode: project.composeMode ?? '',
    composePath: project.composePath ?? '',
    composeContent: project.composeContent ?? '',
    deployEnabled: tri(project.deployEnabled),
    envName: project.envName ?? '',
  }
}

// 空字符串 = 用约定 = null。绝不把 placeholder 的值写进请求体。
const nullable = (value: string): string | null => {
  const trimmed = value.trim()
  return trimmed === '' ? null : trimmed
}

const triState = (value: TriState): boolean | null =>
  value === '' ? null : value === 'true'

const optionalId = (value: string): number | null => (value === '' ? null : Number(value))

export function toRequest(state: SettingsFormState): ProjectRequest {
  return {
    name: state.name.trim(),
    repoUrl: state.repoUrl.trim(),
    gitCredentialId: optionalId(state.gitCredentialId),
    defaultBranch: nullable(state.defaultBranch),
    modulePath: nullable(state.modulePath),
    buildCommand: nullable(state.buildCommand),
    jarGlob: nullable(state.jarGlob),
    registryId: optionalId(state.registryId),
    imageName: nullable(state.imageName),
    tagPushEnabled: triState(state.tagPushEnabled),
    dockerfileMode: state.dockerfileMode === '' ? null : state.dockerfileMode,
    dockerfilePath: nullable(state.dockerfilePath),
    // 覆盖内容只在 OVERRIDE 模式下有意义；切回 REPO 时清空，避免库里留下不生效的陈旧内容
    dockerfileContent: state.dockerfileMode === 'OVERRIDE' ? nullable(state.dockerfileContent) : null,
    composeMode: state.composeMode === '' ? null : state.composeMode,
    composePath: nullable(state.composePath),
    composeContent: state.composeMode === 'OVERRIDE' ? nullable(state.composeContent) : null,
    deployEnabled: triState(state.deployEnabled),
    envName: nullable(state.envName),
  }
}
```

- [ ] **Step 4: 写设置表单**

`web/src/components/settings/SettingsForm.tsx`：

```tsx
import { type FormEvent, useEffect, useState } from 'react'
import type { Credential, Project, ProjectRequest, Registry } from '../../api/types'
import { CONVENTIONS } from '../../lib/conventions'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { Field } from '../ui/Field'
import { Input, Select, Textarea } from '../ui/Input'
import { type SettingsFormState, type TriState, toFormState, toRequest } from './form'

const TRI_OPTIONS: Array<{ value: TriState; label: string }> = [
  { value: '', label: '约定' },
  { value: 'true', label: '启用' },
  { value: 'false', label: '关闭' },
]

export function SettingsForm({
  project,
  credentials,
  registries,
  submitting,
  error,
  onSubmit,
}: {
  project: Project
  credentials: Credential[]
  registries: Registry[]
  submitting: boolean
  error: string | null
  onSubmit: (body: ProjectRequest) => void
}) {
  const [state, setState] = useState<SettingsFormState>(() => toFormState(project))

  useEffect(() => {
    setState(toFormState(project))
  }, [project])

  const set = (patch: Partial<SettingsFormState>) => setState((current) => ({ ...current, ...patch }))

  const submit = (event: FormEvent) => {
    event.preventDefault()
    onSubmit(toRequest(state))
  }

  return (
    <form className="space-y-5" onSubmit={submit}>
      <Card title="仓库" description="代码来源与拉取凭证">
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="项目名称" htmlFor="name" required>
            <Input
              id="name"
              value={state.name}
              onChange={(e) => set({ name: e.target.value })}
              required
              maxLength={100}
            />
          </Field>
          <Field label="仓库地址" htmlFor="repoUrl" required hint="支持 https 与 ssh">
            <Input
              id="repoUrl"
              value={state.repoUrl}
              onChange={(e) => set({ repoUrl: e.target.value })}
              placeholder="https://git.example.com/team/app.git"
              required
              maxLength={500}
            />
          </Field>
          <Field label="Git 凭证" htmlFor="gitCredentialId" hint="留空表示公开仓库，不带任何凭证">
            <Select
              id="gitCredentialId"
              value={state.gitCredentialId}
              onChange={(e) => set({ gitCredentialId: e.target.value })}
            >
              <option value="">约定：不使用凭证</option>
              {credentials.map((credential) => (
                <option key={credential.id} value={credential.id}>
                  {credential.name}（{credential.type}）
                </option>
              ))}
            </Select>
          </Field>
          <Field label="默认分支" htmlFor="defaultBranch" hint={`留空即用约定；${CONVENTIONS.branchHint}`}>
            <Input
              id="defaultBranch"
              value={state.defaultBranch}
              onChange={(e) => set({ defaultBranch: e.target.value })}
              placeholder={CONVENTIONS.branch}
              maxLength={200}
            />
          </Field>
        </div>
      </Card>

      <Card title="构建" description="Maven 打包阶段（阶段 2）">
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="模块路径" htmlFor="modulePath" hint="留空表示单模块，使用仓库根 pom.xml">
            <Input
              id="modulePath"
              value={state.modulePath}
              onChange={(e) => set({ modulePath: e.target.value })}
              placeholder="单模块（仓库根 pom.xml）"
              maxLength={200}
            />
          </Field>
          <Field
            label="产物匹配"
            htmlFor="jarGlob"
            hint={`留空即用约定；${CONVENTIONS.jarGlobHint}`}
          >
            <Input
              id="jarGlob"
              value={state.jarGlob}
              onChange={(e) => set({ jarGlob: e.target.value })}
              placeholder={CONVENTIONS.jarGlob}
              maxLength={200}
            />
          </Field>
          <Field
            label="构建命令"
            htmlFor="buildCommand"
            className="md:col-span-2"
            hint="留空用约定命令；显式填写会原样经 shell 执行，需自行保证跨平台"
          >
            <Input
              id="buildCommand"
              value={state.buildCommand}
              onChange={(e) => set({ buildCommand: e.target.value })}
              placeholder={CONVENTIONS.buildCommand}
              maxLength={1000}
            />
          </Field>
          <p className="text-[11px] leading-4 text-slate-500 md:col-span-2">
            约定：{CONVENTIONS.buildCommandHint}
          </p>
        </div>
      </Card>

      <Card title="镜像" description="阶段 4 构建、阶段 5 推送">
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="镜像仓库" htmlFor="registryId" hint="留空表示只在本机构建，不登录、不推送">
            <Select
              id="registryId"
              value={state.registryId}
              onChange={(e) => set({ registryId: e.target.value })}
            >
              <option value="">约定：不推送镜像</option>
              {registries.map((registry) => (
                <option key={registry.id} value={registry.id}>
                  {registry.name}（{registry.host}）
                </option>
              ))}
            </Select>
          </Field>
          <Field label="镜像名" htmlFor="imageName" hint={`留空用项目 slug；约定地址 ${CONVENTIONS.imageRepo}`}>
            <Input
              id="imageName"
              value={state.imageName}
              onChange={(e) => set({ imageName: e.target.value })}
              placeholder={CONVENTIONS.imageName}
              maxLength={200}
            />
          </Field>
          <Field label="推送 tag" htmlFor="tagPushEnabled" hint="约定为推送；推送失败只记 WARNING，不阻塞镜像产出">
            <Select
              id="tagPushEnabled"
              value={state.tagPushEnabled}
              onChange={(e) => set({ tagPushEnabled: e.target.value as TriState })}
            >
              {TRI_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.value === '' ? '约定：推送' : option.label}
                </option>
              ))}
            </Select>
          </Field>
          <p className="self-end text-[11px] leading-4 text-slate-500">
            镜像 tag 与 git tag、jar 名复用同一个版本号：<code>{'v{pomVersion}-{YYMMDD}-{NN}'}</code>
          </p>
        </div>
      </Card>

      <Card title="Docker" description="Dockerfile 与 compose 的来源">
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="Dockerfile 模式" htmlFor="dockerfileMode" hint="约定使用仓库里的文件；OVERRIDE 会覆盖工作区同一位置">
            <Select
              id="dockerfileMode"
              value={state.dockerfileMode}
              onChange={(e) => set({ dockerfileMode: e.target.value as SettingsFormState['dockerfileMode'] })}
            >
              <option value="">约定：REPO</option>
              <option value="REPO">REPO（使用仓库文件）</option>
              <option value="OVERRIDE">OVERRIDE（平台覆盖）</option>
            </Select>
          </Field>
          <Field label="Dockerfile 路径" htmlFor="dockerfilePath" hint="相对构建工作区根目录">
            <Input
              id="dockerfilePath"
              value={state.dockerfilePath}
              onChange={(e) => set({ dockerfilePath: e.target.value })}
              placeholder={CONVENTIONS.dockerfilePath}
              maxLength={300}
            />
          </Field>
          {state.dockerfileMode === 'OVERRIDE' ? (
            <Field
              label="Dockerfile 内容"
              htmlFor="dockerfileContent"
              className="md:col-span-2"
              hint="写入工作区的 dockerfilePath 位置，覆盖仓库文件"
            >
              <Textarea
                id="dockerfileContent"
                rows={8}
                value={state.dockerfileContent}
                onChange={(e) => set({ dockerfileContent: e.target.value })}
              />
            </Field>
          ) : null}

          <Field label="compose 模式" htmlFor="composeMode" hint="约定使用仓库里的 compose 文件">
            <Select
              id="composeMode"
              value={state.composeMode}
              onChange={(e) => set({ composeMode: e.target.value as SettingsFormState['composeMode'] })}
            >
              <option value="">约定：REPO</option>
              <option value="REPO">REPO（使用仓库文件）</option>
              <option value="OVERRIDE">OVERRIDE（平台覆盖）</option>
            </Select>
          </Field>
          <Field label="compose 路径" htmlFor="composePath" hint={`留空按顺序查找：${CONVENTIONS.composeSearchOrder}`}>
            <Input
              id="composePath"
              value={state.composePath}
              onChange={(e) => set({ composePath: e.target.value })}
              placeholder={CONVENTIONS.composePath}
              maxLength={300}
            />
          </Field>
          {state.composeMode === 'OVERRIDE' ? (
            <Field
              label="compose 内容"
              htmlFor="composeContent"
              className="md:col-span-2"
              hint="支持 {{key}} 变量替换；${KEY} 留给 compose 自己用 .env 替换"
            >
              <Textarea
                id="composeContent"
                rows={10}
                value={state.composeContent}
                onChange={(e) => set({ composeContent: e.target.value })}
              />
            </Field>
          ) : null}
        </div>
      </Card>

      <Card title="部署" description="阶段 6 准备目录、阶段 7 启动容器">
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="启用部署" htmlFor="deployEnabled" hint="关闭后阶段 7 记为 SKIPPED，镜像仍然产出">
            <Select
              id="deployEnabled"
              value={state.deployEnabled}
              onChange={(e) => set({ deployEnabled: e.target.value as TriState })}
            >
              {TRI_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.value === '' ? '约定：启用' : option.label}
                </option>
              ))}
            </Select>
          </Field>
          <Field label="环境名" htmlFor="envName" hint="MVP 单环境，固定 prod；会写入 .env 的 SPRING_PROFILES_ACTIVE">
            <Input
              id="envName"
              value={state.envName}
              onChange={(e) => set({ envName: e.target.value })}
              placeholder={CONVENTIONS.envName}
              maxLength={50}
            />
          </Field>
          <p className="text-[11px] leading-4 text-slate-500 md:col-span-2">
            约定部署命令：<code>{CONVENTIONS.deployCommand}</code>；部署目录 <code>{'{CICD_HOME}'}/deploy/{'{slug}'}</code> 永久保留。
          </p>
        </div>
      </Card>

      {error ? <p className="text-sm text-rose-400">{error}</p> : null}

      <div className="flex items-center gap-2">
        <Button variant="primary" type="submit" disabled={submitting}>
          保存
        </Button>
        <span className="text-[11px] text-slate-500">留空的字段保存为 null，继续跟随约定。</span>
      </div>
    </form>
  )
}
```

- [ ] **Step 5: 写项目布局与设置页**

`web/src/pages/ProjectLayout.tsx`：

```tsx
import { NavLink, Outlet, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { cn } from '../lib/cn'

const TABS = [
  { to: 'settings', label: '设置' },
  { to: 'variables', label: '变量' },
  { to: 'config-outputs', label: '配置输出' },
  { to: 'builds', label: '构建历史' },
  { to: 'deploys', label: '部署记录' },
]

export function ProjectLayout() {
  const { projectId } = useParams()
  const id = Number(projectId)
  const { data: project, loading, error } = useAsync(() => api.projects.get(id), [id])

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-lg font-semibold text-slate-100">
          {project?.name ?? (loading ? '加载中…' : '项目')}
        </h1>
        <p className="mt-0.5 font-mono text-[11px] text-slate-500">{project?.slug ?? ''}</p>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}

      <nav className="flex gap-1 border-b border-slate-800">
        {TABS.map((tab) => (
          <NavLink
            key={tab.to}
            to={tab.to}
            className={({ isActive }) =>
              cn(
                '-mb-px border-b-2 px-3 py-2 text-sm',
                isActive
                  ? 'border-sky-500 text-slate-100'
                  : 'border-transparent text-slate-500 hover:text-slate-300',
              )
            }
          >
            {tab.label}
          </NavLink>
        ))}
      </nav>

      {project ? <Outlet context={{ project }} /> : null}
    </div>
  )
}
```

`web/src/pages/ProjectSettingsPage.tsx`：

```tsx
import { ExternalLink } from 'lucide-react'
import { useState } from 'react'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { Credential, Project, ProjectRequest, Registry } from '../api/types'
import { SettingsForm } from '../components/settings/SettingsForm'
import { Button } from '../components/ui/Button'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { useOutletContext } from 'react-router-dom'

export function ProjectSettingsPage() {
  const { project: initial } = useOutletContext<{ project: Project }>()
  const [project, setProject] = useState(initial)
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const [saved, setSaved] = useState(false)

  const credentials = useAsync(() => api.credentials.list(), [])
  const registries = useAsync(() => api.registries.list(), [])

  const submit = async (body: ProjectRequest) => {
    setSubmitting(true)
    setError(null)
    setSaved(false)
    try {
      const updated = await api.projects.update(project.id, body)
      setProject(updated)
      setSaved(true)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3 rounded-lg border border-slate-800 bg-slate-900/40 px-4 py-2.5">
        <p className="text-xs text-slate-500">
          所有字段留空即「用约定」，数据库存 null；约定值以灰色 placeholder 显示。
        </p>
        <Button
          className="ml-auto"
          type="button"
          disabled
          title="解析预览在 Task 6 接入"
        >
          <ExternalLink className="h-4 w-4" />
          解析预览
        </Button>
      </div>

      {saved ? <p className="text-xs text-emerald-400">已保存</p> : null}

      {credentials.loading || registries.loading ? (
        <Spinner />
      ) : (
        <SettingsForm
          project={project}
          credentials={(credentials.data ?? []) as Credential[]}
          registries={(registries.data ?? []) as Registry[]}
          submitting={submitting}
          error={error}
          onSubmit={submit}
        />
      )}
    </div>
  )
}
```

- [ ] **Step 6: 接路由（嵌套）**

`web/src/App.tsx`：

```tsx
<Route path="/projects/:projectId" element={<ProjectLayout />}>
  <Route index element={<Navigate to="settings" replace />} />
  <Route path="settings" element={<ProjectSettingsPage />} />
</Route>
```

其余 Tab 路由在 Task 5/Task 7 补齐。补导入 `ProjectLayout`、`ProjectSettingsPage`。

- [ ] **Step 7: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（含 SettingsForm 3 个用例）

- [ ] **Step 8: Commit**

```bash
git add web/src
git commit -m "feat: 项目设置表单与约定 placeholder"
```

---

### Task 5: 变量页与配置输出页

**Files:**
- Create: `web/src/lib/parseVariables.ts`
- Create: `web/src/lib/grouping.ts`
- Create: `web/src/components/variables/VariableTable.tsx`
- Create: `web/src/components/variables/PasteImportDialog.tsx`
- Create: `web/src/components/config/ConfigOutputTable.tsx`
- Create: `web/src/components/config/ConfigOutputDialog.tsx`
- Create: `web/src/pages/ProjectVariablesPage.tsx`
- Create: `web/src/pages/ProjectConfigOutputsPage.tsx`
- Modify: `web/src/App.tsx`（新增两条 Tab 路由）
- Test: `web/src/lib/parseVariables.test.ts`

**Interfaces:**
- Consumes: `api.variables.*`、`api.configOutputs.*`
- Produces:
  - `parsePaste(text: string) : { rows: ParsedVariable[]; errors: string[] }`
  - `groupByAnchor(outputs: ConfigOutput[]) : Record<ConfigAnchor, ConfigOutput[]>`
  - `VariableTable`、`PasteImportDialog`、`ConfigOutputTable`、`ConfigOutputDialog`

- [ ] **Step 1: 写失败的解析与分组测试**

`web/src/lib/parseVariables.test.ts`：

```ts
import { describe, expect, it } from 'vitest'
import type { ConfigOutput } from '../api/types'
import { groupByAnchor } from './grouping'
import { parsePaste } from './parseVariables'

describe('parsePaste', () => {
  it('逐行解析 key=value，跳过空行与注释', () => {
    const result = parsePaste(`
# 数据库
spring.datasource.url=jdbc:mysql://db:3306/x

spring.datasource.password=s3cret
    `)
    expect(result.errors).toEqual([])
    expect(result.rows).toEqual([
      { key: 'spring.datasource.url', value: 'jdbc:mysql://db:3306/x' },
      { key: 'spring.datasource.password', value: 's3cret' },
    ])
  })

  it('值里含 = 时只按第一个等号切分', () => {
    const result = parsePaste('app.token=abc=def')
    expect(result.rows[0]).toEqual({ key: 'app.token', value: 'abc=def' })
  })

  it('剥掉 export 前缀与成对引号', () => {
    const result = parsePaste('export app.name="my shop"')
    expect(result.rows[0]).toEqual({ key: 'app.name', value: 'my shop' })
  })

  it('兼容 CRLF 与前后空白', () => {
    const result = parsePaste('a.b=1\r\n  c.d = 2  \r\n')
    expect(result.rows).toEqual([
      { key: 'a.b', value: '1' },
      { key: 'c.d', value: '2' },
    ])
  })

  it('非法 key 与缺等号的行进入 errors，不影响其它行', () => {
    const result = parsePaste('Bad Key=1\noops\nok.key=2')
    expect(result.rows).toEqual([{ key: 'ok.key', value: '2' }])
    expect(result.errors).toHaveLength(2)
    expect(result.errors[0]).toContain('第 1 行')
    expect(result.errors[1]).toContain('第 2 行')
  })

  it('重复 key 以后者为准并提示', () => {
    const result = parsePaste('app.port=8080\napp.port=9090')
    expect(result.rows).toEqual([{ key: 'app.port', value: '9090' }])
    expect(result.errors[0]).toContain('重复')
  })
})

describe('groupByAnchor', () => {
  const output = (id: number, anchor: 'BUILD' | 'DEPLOY', sort: number): ConfigOutput => ({
    id,
    name: `o${id}`,
    format: 'ENV',
    anchor,
    targetPath: '.env',
    template: null,
    enabled: true,
    sort,
  })

  it('按 anchor 分组并按 sort、id 排序', () => {
    const groups = groupByAnchor([output(2, 'DEPLOY', 5), output(1, 'DEPLOY', 1), output(3, 'BUILD', 0)])
    expect(groups.DEPLOY.map((o) => o.id)).toEqual([1, 2])
    expect(groups.BUILD.map((o) => o.id)).toEqual([3])
  })

  it('没有某锚点时给空数组而不是 undefined', () => {
    expect(groupByAnchor([]).BUILD).toEqual([])
  })
})
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- parseVariables`
Expected: FAIL，找不到 `./parseVariables`

- [ ] **Step 3: 写解析与分组**

`web/src/lib/parseVariables.ts`：

```ts
// 与后端 VariableService 的 KEY_PATTERN 保持一致：
// 小写点号命名，段内允许数字与下划线
const KEY_PATTERN = /^[a-z][a-z0-9]*(\.[a-z][a-z0-9_]*)*$/

export interface ParsedVariable {
  key: string
  value: string
}

export interface ParseResult {
  rows: ParsedVariable[]
  errors: string[]
}

function stripQuotes(value: string): string {
  if (value.length >= 2) {
    const first = value[0]
    const last = value[value.length - 1]
    if ((first === '"' || first === "'") && first === last) {
      return value.slice(1, -1)
    }
  }
  return value
}

export function parsePaste(text: string): ParseResult {
  const rows: ParsedVariable[] = []
  const errors: string[] = []
  const seenAt = new Map<string, number>()

  text.split(/\r?\n/).forEach((raw, index) => {
    const lineNo = index + 1
    const line = raw.trim()
    if (line === '' || line.startsWith('#')) {
      return
    }
    const body = line.startsWith('export ') ? line.slice('export '.length).trim() : line
    const equals = body.indexOf('=')
    if (equals <= 0) {
      errors.push(`第 ${lineNo} 行：缺少 key=value 格式`)
      return
    }
    const key = body.slice(0, equals).trim()
    const value = stripQuotes(body.slice(equals + 1).trim())
    if (!KEY_PATTERN.test(key)) {
      errors.push(`第 ${lineNo} 行：key "${key}" 必须是小写点号命名`)
      return
    }
    const previousLine = seenAt.get(key)
    if (previousLine !== undefined) {
      errors.push(`第 ${lineNo} 行：key "${key}" 与第 ${previousLine} 行重复，以后者为准`)
    }
    seenAt.set(key, lineNo)

    const existing = rows.findIndex((row) => row.key === key)
    if (existing >= 0) {
      rows[existing] = { key, value }
    } else {
      rows.push({ key, value })
    }
  })

  return { rows, errors }
}
```

`web/src/lib/grouping.ts`：

```ts
import type { ConfigAnchor, ConfigOutput, PreviewFile } from '../api/types'

function bySortThenId(a: ConfigOutput, b: ConfigOutput): number {
  return a.sort - b.sort || a.id - b.id
}

export function groupByAnchor(outputs: ConfigOutput[]): Record<ConfigAnchor, ConfigOutput[]> {
  const groups: Record<ConfigAnchor, ConfigOutput[]> = { DEPLOY: [], BUILD: [] }
  outputs.forEach((output) => groups[output.anchor].push(output))
  groups.DEPLOY.sort(bySortThenId)
  groups.BUILD.sort(bySortThenId)
  return groups
}

export function groupPreviewFiles(files: PreviewFile[]): Record<ConfigAnchor, PreviewFile[]> {
  const groups: Record<ConfigAnchor, PreviewFile[]> = { DEPLOY: [], BUILD: [] }
  files.forEach((file) => groups[file.anchor].push(file))
  return groups
}
```

- [ ] **Step 4: 写变量表、粘贴导入与变量页**

`web/src/components/variables/VariableTable.tsx`：

```tsx
import { Trash2 } from 'lucide-react'
import type { ProjectVariable } from '../../api/types'
import { Badge } from '../ui/Badge'
import { Button } from '../ui/Button'

export function VariableTable({
  variables,
  onDelete,
}: {
  variables: ProjectVariable[]
  onDelete: (key: string) => void
}) {
  return (
    <table className="w-full text-left text-xs">
      <thead className="text-slate-500">
        <tr>
          <th className="py-1.5 font-medium">key</th>
          <th className="py-1.5 font-medium">值</th>
          <th className="py-1.5 font-medium">敏感</th>
          <th className="py-1.5 font-medium">备注</th>
          <th className="py-1.5" />
        </tr>
      </thead>
      <tbody className="text-slate-300">
        {variables.map((variable) => (
          <tr key={variable.key} className="border-t border-slate-800">
            <td className="py-1.5 font-mono text-[11px] text-slate-200">{variable.key}</td>
            <td className="max-w-[320px] truncate py-1.5 font-mono text-[11px] text-slate-400">
              {variable.isSecret ? '********' : (variable.value ?? '')}
            </td>
            <td className="py-1.5">{variable.isSecret ? <Badge tone="warning">敏感</Badge> : '—'}</td>
            <td className="py-1.5 text-slate-500">{variable.remark ?? '—'}</td>
            <td className="py-1.5 text-right">
              <Button
                variant="ghost"
                aria-label={`删除 ${variable.key}`}
                onClick={() => onDelete(variable.key)}
              >
                <Trash2 className="h-3.5 w-3.5" />
              </Button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
```

`web/src/components/variables/PasteImportDialog.tsx`：

```tsx
import { useMemo, useState } from 'react'
import { errorMessage } from '../../api/client'
import { api } from '../../api/endpoints'
import { parsePaste } from '../../lib/parseVariables'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Textarea } from '../ui/Input'

export function PasteImportDialog({
  projectId,
  open,
  onClose,
  onImported,
}: {
  projectId: number
  open: boolean
  onClose: () => void
  onImported: () => void
}) {
  const [text, setText] = useState('')
  const [secret, setSecret] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const parsed = useMemo(() => parsePaste(text), [text])

  const importAll = async () => {
    setBusy(true)
    setError(null)
    try {
      // 串行提交：保证 upsert 顺序与粘贴顺序一致，失败时能精确定位到 key
      for (const row of parsed.rows) {
        await api.variables.upsert(projectId, { key: row.key, value: row.value, isSecret: secret })
      }
      setText('')
      onImported()
      onClose()
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open={open}
      title="逐行粘贴导入"
      onClose={onClose}
      widthClass="max-w-2xl"
      footer={
        <>
          <Button onClick={onClose}>取消</Button>
          <Button variant="primary" onClick={importAll} disabled={busy || parsed.rows.length === 0}>
            导入 {parsed.rows.length} 条
          </Button>
        </>
      }
    >
      <div className="space-y-3">
        <p className="text-xs text-slate-500">
          每行一条 <code>key=value</code>，支持 <code>#</code> 注释与 <code>export</code> 前缀；key 必须是点号小写。
        </p>
        <Textarea
          rows={10}
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder={'spring.datasource.url=jdbc:mysql://db:3306/app\nspring.datasource.password=s3cret'}
        />
        <label className="flex items-center gap-2 text-xs text-slate-400">
          <input type="checkbox" checked={secret} onChange={(event) => setSecret(event.target.checked)} />
          全部标记为敏感（写入、预览、日志一律打码）
        </label>

        {parsed.errors.length > 0 ? (
          <ul className="space-y-1 rounded-md border border-amber-900 bg-amber-950/40 p-2 text-[11px] text-amber-300">
            {parsed.errors.map((message) => (
              <li key={message}>{message}</li>
            ))}
          </ul>
        ) : null}

        {parsed.rows.length > 0 ? (
          <div className="max-h-40 overflow-auto rounded-md border border-slate-800">
            <table className="w-full text-left text-[11px]">
              <thead className="bg-slate-900 text-slate-500">
                <tr>
                  <th className="px-2 py-1 font-medium">key</th>
                  <th className="px-2 py-1 font-medium">值</th>
                </tr>
              </thead>
              <tbody className="text-slate-400">
                {parsed.rows.map((row) => (
                  <tr key={row.key} className="border-t border-slate-800">
                    <td className="px-2 py-1 font-mono">{row.key}</td>
                    <td className="px-2 py-1 font-mono">{secret ? '********' : row.value}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}

        {error ? <p className="text-xs text-rose-400">{error}</p> : null}
      </div>
    </Dialog>
  )
}
```

`web/src/pages/ProjectVariablesPage.tsx`：

```tsx
import { type FormEvent, useState } from 'react'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { PasteImportDialog } from '../components/variables/PasteImportDialog'
import { VariableTable } from '../components/variables/VariableTable'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Field } from '../components/ui/Field'
import { Input } from '../components/ui/Input'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { useParams } from 'react-router-dom'

export function ProjectVariablesPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(() => api.variables.list(projectId), [projectId])

  const [key, setKey] = useState('')
  const [value, setValue] = useState('')
  const [secret, setSecret] = useState(false)
  const [remark, setRemark] = useState('')
  const [importing, setImporting] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setActionError(null)
    try {
      await api.variables.upsert(projectId, {
        key: key.trim(),
        value,
        isSecret: secret,
        remark: remark.trim() || null,
      })
      setKey('')
      setValue('')
      setSecret(false)
      setRemark('')
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  const remove = async (target: string) => {
    if (!window.confirm(`删除变量 ${target}？`)) {
      return
    }
    try {
      await api.variables.remove(projectId, target)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  return (
    <div className="space-y-4">
      <Card
        title="变量表"
        description="一张表驱动 .env / properties / yml 三种输出；key 统一小写点号"
        actions={
          <Button onClick={() => setImporting(true)}>逐行粘贴导入</Button>
        }
      >
        <form className="grid gap-3 md:grid-cols-5" onSubmit={submit}>
          <Field label="key" htmlFor="var-key">
            <Input
              id="var-key"
              value={key}
              onChange={(event) => setKey(event.target.value)}
              placeholder="spring.datasource.password"
              required
            />
          </Field>
          <Field label="值" htmlFor="var-value" hint="可留空，等于输出 KEY=">
            <Input id="var-value" value={value} onChange={(event) => setValue(event.target.value)} />
          </Field>
          <Field label="备注" htmlFor="var-remark">
            <Input id="var-remark" value={remark} onChange={(event) => setRemark(event.target.value)} />
          </Field>
          <div className="flex items-end gap-2 pb-1">
            <label className="flex items-center gap-1.5 text-xs text-slate-400">
              <input
                type="checkbox"
                checked={secret}
                onChange={(event) => setSecret(event.target.checked)}
              />
              敏感
            </label>
          </div>
          <div className="flex items-end">
            <Button variant="primary" type="submit">
              保存变量
            </Button>
          </div>
        </form>

        {actionError ? <p className="mt-2 text-xs text-rose-400">{actionError}</p> : null}

        <div className="mt-4">
          {loading ? <Spinner /> : null}
          {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}
          {data && data.length === 0 ? <EmptyState title="还没有变量" hint="可以逐条添加，也可以整段粘贴 .env" /> : null}
          {data && data.length > 0 ? <VariableTable variables={data} onDelete={remove} /> : null}
        </div>
      </Card>

      <p className="text-[11px] text-slate-600">
        敏感变量的明文只在后端解密后写入部署目录的配置文件；预览、日志与快照里都是 <code>********</code>。
      </p>

      <PasteImportDialog
        projectId={projectId}
        open={importing}
        onClose={() => setImporting(false)}
        onImported={reload}
      />
    </div>
  )
}
```

- [ ] **Step 5: 写配置输出表、对话框与页面**

`web/src/components/config/ConfigOutputTable.tsx`：

```tsx
import { Pencil, Trash2 } from 'lucide-react'
import type { ConfigOutput } from '../../api/types'
import { Badge } from '../ui/Badge'
import { Button } from '../ui/Button'
import { EmptyState } from '../ui/EmptyState'

export function ConfigOutputTable({
  outputs,
  emptyHint,
  onEdit,
  onDelete,
}: {
  outputs: ConfigOutput[]
  emptyHint: string
  onEdit: (output: ConfigOutput) => void
  onDelete: (output: ConfigOutput) => void
}) {
  if (outputs.length === 0) {
    return <EmptyState title="没有配置输出" hint={emptyHint} />
  }
  return (
    <table className="w-full text-left text-xs">
      <thead className="text-slate-500">
        <tr>
          <th className="py-1.5 font-medium">名称</th>
          <th className="py-1.5 font-medium">格式</th>
          <th className="py-1.5 font-medium">落点</th>
          <th className="py-1.5 font-medium">排序</th>
          <th className="py-1.5 font-medium">状态</th>
          <th className="py-1.5" />
        </tr>
      </thead>
      <tbody className="text-slate-300">
        {outputs.map((output) => (
          <tr key={output.id} className="border-t border-slate-800">
            <td className="py-1.5 text-slate-200">{output.name}</td>
            <td className="py-1.5 font-mono text-[11px]">{output.format}</td>
            <td className="py-1.5 font-mono text-[11px] text-slate-400">{output.targetPath}</td>
            <td className="py-1.5 text-slate-500">{output.sort}</td>
            <td className="py-1.5">
              {output.enabled ? <Badge tone="success">启用</Badge> : <Badge tone="muted">停用</Badge>}
            </td>
            <td className="space-x-1 py-1.5 text-right">
              <Button variant="ghost" aria-label={`编辑 ${output.name}`} onClick={() => onEdit(output)}>
                <Pencil className="h-3.5 w-3.5" />
              </Button>
              <Button variant="ghost" aria-label={`删除 ${output.name}`} onClick={() => onDelete(output)}>
                <Trash2 className="h-3.5 w-3.5" />
              </Button>
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}
```

`web/src/components/config/ConfigOutputDialog.tsx`：

```tsx
import { type FormEvent, useEffect, useState } from 'react'
import { errorMessage } from '../../api/client'
import { api } from '../../api/endpoints'
import type { ConfigAnchor, ConfigFormat, ConfigOutput, ConfigOutputRequest } from '../../api/types'
import { Button } from '../ui/Button'
import { Dialog } from '../ui/Dialog'
import { Field } from '../ui/Field'
import { Input, Select, Textarea } from '../ui/Input'

const EMPTY: ConfigOutputRequest = {
  name: '',
  format: 'ENV',
  anchor: 'DEPLOY',
  targetPath: '.env',
  template: null,
  enabled: true,
  sort: 0,
}

export function ConfigOutputDialog({
  projectId,
  open,
  editing,
  onClose,
  onSaved,
}: {
  projectId: number
  open: boolean
  editing: ConfigOutput | null
  onClose: () => void
  onSaved: () => void
}) {
  const [form, setForm] = useState<ConfigOutputRequest>(EMPTY)
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    if (!open) {
      return
    }
    setForm(
      editing
        ? {
            name: editing.name,
            format: editing.format,
            anchor: editing.anchor,
            targetPath: editing.targetPath,
            template: editing.template,
            enabled: editing.enabled,
            sort: editing.sort,
          }
        : EMPTY,
    )
    setError(null)
  }, [open, editing])

  const set = (patch: Partial<ConfigOutputRequest>) => setForm((current) => ({ ...current, ...patch }))

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError(null)
    try {
      const body: ConfigOutputRequest = {
        ...form,
        name: form.name.trim(),
        targetPath: form.targetPath.trim(),
        template: form.format === 'CUSTOM' ? (form.template ?? '') : null,
      }
      if (editing) {
        await api.configOutputs.update(projectId, editing.id, body)
      } else {
        await api.configOutputs.create(projectId, body)
      }
      onSaved()
      onClose()
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Dialog
      open={open}
      title={editing ? '编辑配置输出' : '新增配置输出'}
      onClose={onClose}
      widthClass="max-w-2xl"
      footer={
        <>
          <Button onClick={onClose}>取消</Button>
          <Button variant="primary" type="submit" form="config-output-form" disabled={busy}>
            保存
          </Button>
        </>
      }
    >
      <form id="config-output-form" className="space-y-4" onSubmit={submit}>
        <div className="grid gap-4 md:grid-cols-2">
          <Field label="名称" htmlFor="co-name" required>
            <Input
              id="co-name"
              value={form.name}
              onChange={(event) => set({ name: event.target.value })}
              placeholder="app-prod-yml"
              required
              maxLength={100}
            />
          </Field>
          <Field label="格式" htmlFor="co-format">
            <Select
              id="co-format"
              value={form.format}
              onChange={(event) => set({ format: event.target.value as ConfigFormat })}
            >
              <option value="ENV">ENV（.env）</option>
              <option value="PROPERTIES">PROPERTIES</option>
              <option value="YML">YML</option>
              <option value="CUSTOM">CUSTOM（自定义模板）</option>
            </Select>
          </Field>
          <Field label="生效时机" htmlFor="co-anchor" hint="DEPLOY 在阶段 6 渲染；BUILD 在阶段 1 渲染进工作区">
            <Select
              id="co-anchor"
              value={form.anchor}
              onChange={(event) => set({ anchor: event.target.value as ConfigAnchor })}
            >
              <option value="DEPLOY">DEPLOY（默认，落部署目录）</option>
              <option value="BUILD">BUILD（落构建工作区）</option>
            </Select>
          </Field>
          <Field label="落点路径" htmlFor="co-path" required hint="相对基准目录，不能含 ..">
            <Input
              id="co-path"
              value={form.targetPath}
              onChange={(event) => set({ targetPath: event.target.value })}
              placeholder="config/application-prod.yml"
              required
              maxLength={300}
            />
          </Field>
          <Field label="排序" htmlFor="co-sort">
            <Input
              id="co-sort"
              type="number"
              value={form.sort}
              onChange={(event) => set({ sort: Number(event.target.value) })}
            />
          </Field>
          <div className="flex items-end pb-1">
            <label className="flex items-center gap-1.5 text-xs text-slate-400">
              <input
                type="checkbox"
                checked={form.enabled}
                onChange={(event) => set({ enabled: event.target.checked })}
              />
              启用
            </label>
          </div>
          {form.format === 'CUSTOM' ? (
            <Field
              label="模板内容"
              htmlFor="co-template"
              className="md:col-span-2"
              hint="支持 {{key}} 占位符，引用未定义变量会渲染失败"
            >
              <Textarea
                id="co-template"
                rows={10}
                value={form.template ?? ''}
                onChange={(event) => set({ template: event.target.value })}
              />
            </Field>
          ) : null}
        </div>
        {error ? <p className="text-xs text-rose-400">{error}</p> : null}
      </form>
    </Dialog>
  )
}
```

`web/src/pages/ProjectConfigOutputsPage.tsx`：

```tsx
import { Plus } from 'lucide-react'
import { useState } from 'react'
import { useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { ConfigOutput } from '../api/types'
import { ConfigOutputDialog } from '../components/config/ConfigOutputDialog'
import { ConfigOutputTable } from '../components/config/ConfigOutputTable'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { groupByAnchor } from '../lib/grouping'

export function ProjectConfigOutputsPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(() => api.configOutputs.list(projectId), [projectId])
  const [dialogOpen, setDialogOpen] = useState(false)
  const [editing, setEditing] = useState<ConfigOutput | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const groups = groupByAnchor(data ?? [])

  const remove = async (output: ConfigOutput) => {
    if (!window.confirm(`删除配置输出 ${output.name}？`)) {
      return
    }
    try {
      await api.configOutputs.remove(projectId, output.id)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center gap-3">
        <p className="text-xs text-slate-500">
          一张变量表驱动全部输出；同一份内容既能生成 <code>.env</code>，也能生成 yml。
        </p>
        <Button
          variant="primary"
          className="ml-auto"
          onClick={() => {
            setEditing(null)
            setDialogOpen(true)
          }}
        >
          <Plus className="h-4 w-4" />
          新增输出
        </Button>
      </div>

      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}
      {actionError ? <p className="text-sm text-rose-400">{actionError}</p> : null}

      <Card
        title="DEPLOY 锚点"
        description="阶段 6 渲染到部署目录，改配置重启即可生效，不用重建镜像"
      >
        <ConfigOutputTable
          outputs={groups.DEPLOY}
          emptyHint="常见组合：.env（ENV）+ config/application-prod.yml（YML）"
          onEdit={(output) => {
            setEditing(output)
            setDialogOpen(true)
          }}
          onDelete={remove}
        />
      </Card>

      <Card
        title="BUILD 锚点"
        description="阶段 1 渲染进构建工作区，针对要烤进镜像的配置；不参与解析预览"
      >
        <ConfigOutputTable
          outputs={groups.BUILD}
          emptyHint="没有需要打进 jar 的配置就留空"
          onEdit={(output) => {
            setEditing(output)
            setDialogOpen(true)
          }}
          onDelete={remove}
        />
      </Card>

      <ConfigOutputDialog
        projectId={projectId}
        open={dialogOpen}
        editing={editing}
        onClose={() => setDialogOpen(false)}
        onSaved={reload}
      />
    </div>
  )
}
```

- [ ] **Step 6: 接路由**

`web/src/App.tsx` 在 `/projects/:projectId` 下补两条：

```tsx
<Route path="variables" element={<ProjectVariablesPage />} />
<Route path="config-outputs" element={<ProjectConfigOutputsPage />} />
```

- [ ] **Step 7: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（含 parseVariables 8 个用例）

- [ ] **Step 8: Commit**

```bash
git add web/src
git commit -m "feat: 变量表、逐行粘贴导入与配置输出分组"
```

---

### Task 6: 解析预览抽屉

**Files:**
- Create: `web/src/components/preview/PreviewDrawer.tsx`
- Modify: `web/src/pages/ProjectSettingsPage.tsx`（接线预览按钮）
- Test: `web/src/components/preview/PreviewDrawer.test.tsx`

**Interfaces:**
- Consumes: `GET /api/projects/{id}/preview` → `PreviewResponse`
- Produces: `PreviewDrawer({ projectId, open, onClose, load? })`

- [ ] **Step 1: 写失败的抽屉测试**

`web/src/components/preview/PreviewDrawer.test.tsx`：

```tsx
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
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- PreviewDrawer`
Expected: FAIL，找不到 `./PreviewDrawer`

- [ ] **Step 3: 写抽屉**

`web/src/components/preview/PreviewDrawer.tsx`：

```tsx
import { Copy, RefreshCw, X } from 'lucide-react'
import { useEffect, useState } from 'react'
import { ApiError, errorMessage } from '../../api/client'
import { api } from '../../api/endpoints'
import type { PreviewResponse } from '../../api/types'
import { useAsync } from '../../hooks/useAsync'
import { groupPreviewFiles } from '../../lib/grouping'

type Loader = (projectId: number) => Promise<PreviewResponse>

export function PreviewDrawer({
  projectId,
  open,
  onClose,
  load = api.projects.preview,
}: {
  projectId: number
  open: boolean
  onClose: () => void
  load?: Loader
}) {
  if (!open) {
    return null
  }
  return <DrawerBody projectId={projectId} onClose={onClose} load={load} />
}

function DrawerBody({
  projectId,
  onClose,
  load,
}: {
  projectId: number
  onClose: () => void
  load: Loader
}) {
  const { data, loading, error, reload } = useAsync(() => load(projectId), [projectId])

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        onClose()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])

  const groups = groupPreviewFiles(data?.files ?? [])

  return (
    <div className="fixed inset-0 z-40 flex justify-end bg-slate-950/70" onClick={onClose} role="presentation">
      <aside
        role="dialog"
        aria-modal="true"
        aria-label="解析预览"
        className="flex h-full w-full max-w-3xl flex-col border-l border-slate-800 bg-slate-950"
        onClick={(event) => event.stopPropagation()}
      >
        <header className="flex items-center gap-2 border-b border-slate-800 px-4 py-3">
          <h2 className="text-sm font-semibold text-slate-100">解析预览</h2>
          <span className="text-[11px] text-slate-500">敏感值已由后端脱敏为 ********</span>
          <button
            type="button"
            onClick={reload}
            className="ml-auto rounded p-1 text-slate-500 hover:bg-slate-800 hover:text-slate-300"
            aria-label="刷新预览"
          >
            <RefreshCw className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={onClose}
            className="rounded p-1 text-slate-500 hover:bg-slate-800 hover:text-slate-300"
            aria-label="关闭"
          >
            <X className="h-4 w-4" />
          </button>
        </header>

        <div className="flex-1 space-y-5 overflow-auto p-4">
          {loading ? <p className="text-xs text-slate-500">解析中…</p> : null}
          {error ? (
            <div className="rounded-md border border-rose-900 bg-rose-950/40 p-3 text-xs text-rose-300">
              <p>{errorMessage(error)}</p>
              {error instanceof ApiError && error.code === 'RENDER_FAILED' ? (
                <p className="mt-1 text-rose-400/80">
                  渲染失败通常来自变量层级冲突（如 app 与 app.name 同时存在）或模板引用了未定义变量。
                </p>
              ) : null}
            </div>
          ) : null}

          {data ? (
            <>
              <section>
                <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-500">
                  最终设置
                </h3>
                <dl className="grid grid-cols-1 gap-x-6 gap-y-1 text-xs md:grid-cols-2">
                  <Row label="分支" value={data.settings.branch} mono />
                  <Row label="模块" value={data.settings.modulePath ?? '（单模块）'} mono />
                  <Row label="构建命令" value={data.settings.buildCommand} mono wide />
                  <Row label="产物" value={data.settings.jarGlob} mono />
                  <Row label="Dockerfile" value={data.settings.dockerfilePath} mono />
                  <Row label="compose" value={data.settings.composeFileName} mono />
                  <Row label="镜像仓库地址" value={data.settings.imageRepo} mono />
                  <Row label="环境" value={data.settings.envName} mono />
                  <Row label="推送 tag" value={data.settings.tagPushEnabled ? '是' : '否'} />
                  <Row label="启用部署" value={data.settings.deployEnabled ? '是' : '否'} />
                  <Row
                    label="工作区"
                    value={`{CICD_HOME}/workspaces/${data.slug}/{buildNo}`}
                    mono
                    wide
                  />
                  <Row label="部署目录" value={`{CICD_HOME}/deploy/${data.slug}`} mono wide />
                  <Row label="日志" value={`{CICD_HOME}/logs/${data.slug}/{buildNo}.log`} mono wide />
                </dl>
              </section>

              <section>
                <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-500">
                  变量（脱敏后）
                </h3>
                <table className="w-full text-left text-[11px]">
                  <tbody className="text-slate-400">
                    {data.variables.map((variable) => (
                      <tr key={variable.key} className="border-t border-slate-800">
                        <td className="py-1 font-mono text-slate-300">{variable.key}</td>
                        <td className="py-1 font-mono">{variable.value ?? ''}</td>
                        <td className="py-1 text-right text-slate-600">{variable.secret ? '敏感' : ''}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                {data.variables.length === 0 ? (
                  <p className="text-[11px] text-slate-600">没有变量</p>
                ) : null}
              </section>

              <FileGroup
                title="DEPLOY · 阶段 6 渲染 → 部署目录"
                files={groups.DEPLOY}
                emptyHint="没有 DEPLOY 锚点的启用输出；阶段 6 只会写 .env 与部署目录本身"
              />
              <FileGroup
                title="BUILD · 阶段 1 渲染 → 构建工作区"
                files={groups.BUILD}
                emptyHint="预览接口只返回 DEPLOY 锚点的文件"
              />
            </>
          ) : null}
        </div>
      </aside>
    </div>
  )
}

function Row({
  label,
  value,
  mono,
  wide,
}: {
  label: string
  value: string
  mono?: boolean
  wide?: boolean
}) {
  return (
    <div className={`flex gap-2 border-b border-slate-900 py-1 ${wide ? 'md:col-span-2' : ''}`}>
      <dt className="w-24 shrink-0 text-slate-500">{label}</dt>
      <dd className={`min-w-0 flex-1 break-all ${mono ? 'font-mono text-slate-300' : 'text-slate-300'}`}>
        {value}
      </dd>
    </div>
  )
}

function FileGroup({
  title,
  files,
  emptyHint,
}: {
  title: string
  files: PreviewResponse['files']
  emptyHint: string
}) {
  return (
    <section>
      <h3 className="mb-2 text-xs font-semibold uppercase tracking-wide text-slate-500">{title}</h3>
      {files.length === 0 ? (
        <p className="text-[11px] text-slate-600">{emptyHint}</p>
      ) : (
        <div className="space-y-3">
          {files.map((file) => (
            <FileBlock key={file.name} name={file.name} targetPath={file.targetPath} content={file.content} />
          ))}
        </div>
      )}
    </section>
  )
}

function FileBlock({ name, targetPath, content }: { name: string; targetPath: string; content: string }) {
  const [copied, setCopied] = useState(false)

  const copy = async () => {
    await navigator.clipboard.writeText(content)
    setCopied(true)
    window.setTimeout(() => setCopied(false), 1500)
  }

  return (
    <div className="overflow-hidden rounded-lg border border-slate-800">
      <div className="flex items-center gap-2 bg-slate-900 px-3 py-1.5">
        <span className="text-xs text-slate-300">{name}</span>
        <span className="font-mono text-[11px] text-slate-500">{targetPath}</span>
        <button
          type="button"
          onClick={copy}
          className="ml-auto flex items-center gap-1 text-[11px] text-slate-500 hover:text-slate-300"
        >
          <Copy className="h-3 w-3" />
          {copied ? '已复制' : '复制'}
        </button>
      </div>
      <pre className="max-h-64 overflow-auto bg-slate-950 p-3 font-mono text-[11px] leading-5 text-slate-300">
        {content}
      </pre>
    </div>
  )
}
```

- [ ] **Step 4: 接线预览按钮**

`web/src/pages/ProjectSettingsPage.tsx` 里把占位按钮换成可用按钮，并在页面底部渲染抽屉：

```tsx
import { PreviewDrawer } from '../components/preview/PreviewDrawer'

// 组件内新增
const [previewOpen, setPreviewOpen] = useState(false)

<Button className="ml-auto" type="button" onClick={() => setPreviewOpen(true)}>
  <ExternalLink className="h-4 w-4" />
  解析预览
</Button>

<PreviewDrawer projectId={project.id} open={previewOpen} onClose={() => setPreviewOpen(false)} />
```

- [ ] **Step 5: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（含 PreviewDrawer 4 个用例）

- [ ] **Step 6: Commit**

```bash
git add web/src
git commit -m "feat: 解析预览抽屉（按锚点分组，敏感值原样展示后端脱敏结果）"
```

---

### Task 7: 构建详情页（7 阶段时间线 + SSE 日志）

**Files:**
- Create: `web/src/lib/build.ts`
- Create: `web/src/hooks/useEventSource.ts`
- Create: `web/src/components/build/StageTimeline.tsx`
- Create: `web/src/components/build/LogPanel.tsx`
- Create: `web/src/pages/ProjectBuildsPage.tsx`
- Create: `web/src/pages/ProjectDeploysPage.tsx`
- Create: `web/src/pages/BuildDetailPage.tsx`
- Create: `web/src/test/fakeEventSource.ts`
- Modify: `web/src/App.tsx`（新增构建历史、部署记录、构建详情路由）
- Test: `web/src/lib/build.test.ts`
- Test: `web/src/components/build/StageTimeline.test.tsx`
- Test: `web/src/hooks/useEventSource.test.tsx`

**Interfaces:**
- Consumes: `GET /api/builds/{id}`、`GET /api/builds?projectId`、`POST /api/builds/{id}/cancel`、`POST /api/builds/{id}/retag`、`POST /api/projects/{id}/deploys`、`GET /api/builds/{id}/stream?offset=N`、`GET /api/builds/{id}/log`
- Produces:
  - `applyLogEvent(state, payload) : LogState`（offset 单调、只追加）
  - `upsertStage(stages, event) : StageResponse[]`、`isTerminal(status)`
  - `useBuildStream(buildId, options)`（事件 `log` / `stage` / `status`，退避重连）
  - `StageTimeline`、`LogPanel`

**SSE 三个事件的职责边界（写死在 `useBuildStream` 里，不要合并）：**

| 事件 | 载荷 | 前端处理 | 不做什么 |
|---|---|---|---|
| `log` | `{offset, lines[]}` | 用 `applyLogEvent` 追加到 `lines`，把 `offset` 存进 ref 供重连复用 | 不解析行内容、不打码、不截断（脱敏与阶段前缀都由后端完成） |
| `stage` | `{stage, status, message}` | `upsertStage` 就地更新/补齐该阶段 | 不重排数组顺序；渲染顺序由 `STAGE_ORDER` 决定 |
| `status` | `{status}` | 更新构建状态、`close()` 连接、`reload()` 补齐 `finishedAt`/`durationMs` | 不再重连；终态后前端不再发起 stream 请求 |

连接参数只有 `offset`：`GET /api/builds/{id}/stream?offset={logRef.current.offset}`，首帧为 0（等于"从头补全历史日志"）。`EventSource` 原生的自动重连会复用旧 URL，所以代码里 `onerror` 一律先 `close()` 再按 1s→2s→4s…（上限 15s）重建，保证 offset 是新的。

- [ ] **Step 1: 写失败的纯函数与时间线测试**

`web/src/lib/build.test.ts`：

```ts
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
```

`web/src/components/build/StageTimeline.test.tsx`：

```tsx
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
```

`web/src/hooks/useEventSource.test.tsx`：

```tsx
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
```

- [ ] **Step 2: 确认失败**

Run: `cd web && npm test -- build.test StageTimeline useEventSource`
Expected: FAIL，找不到 `./build` / `./StageTimeline` / `./useEventSource`

- [ ] **Step 3: 写纯函数与 fake EventSource**

`web/src/lib/build.ts`：

```ts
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
```

`web/src/test/fakeEventSource.ts`：

```ts
import { vi } from 'vitest'

type Listener = (event: Event) => void

export class FakeEventSource {
  static instances: FakeEventSource[] = []

  static install(): void {
    FakeEventSource.instances = []
    vi.stubGlobal('EventSource', FakeEventSource)
  }

  static latest(): FakeEventSource {
    const instance = FakeEventSource.instances[FakeEventSource.instances.length - 1]
    if (!instance) {
      throw new Error('EventSource 尚未创建')
    }
    return instance
  }

  readonly CONNECTING = 0
  readonly OPEN = 1
  readonly CLOSED = 2
  readonly url: string
  readonly withCredentials = false
  readyState = 1
  onopen: ((event: Event) => void) | null = null
  onerror: ((event: Event) => void) | null = null
  onmessage: ((event: MessageEvent) => void) | null = null

  private readonly listeners = new Map<string, Set<Listener>>()

  constructor(url: string) {
    this.url = url
    FakeEventSource.instances.push(this)
    // 真实 EventSource 的 open 是异步的，这里保持同样时序
    void Promise.resolve().then(() => this.onopen?.(new Event('open')))
  }

  addEventListener(type: string, listener: Listener): void {
    const set = this.listeners.get(type) ?? new Set<Listener>()
    set.add(listener)
    this.listeners.set(type, set)
  }

  removeEventListener(type: string, listener: Listener): void {
    this.listeners.get(type)?.delete(listener)
  }

  close(): void {
    this.readyState = this.CLOSED
  }

  emit(type: string, payload: unknown): void {
    const event = new MessageEvent(type, { data: JSON.stringify(payload) })
    this.listeners.get(type)?.forEach((listener) => listener(event))
  }

  fail(): void {
    this.readyState = this.CLOSED
    this.onerror?.(new Event('error'))
  }
}

export function installFakeEventSource(): void {
  FakeEventSource.install()
}
```

- [ ] **Step 4: 写 SSE hook**

`web/src/hooks/useEventSource.ts`：

```ts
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

    const connect = () => {
      if (disposed) {
        return
      }
      source = new EventSource(api.builds.streamUrl(buildId, callbacks.current.getOffset()))

      source.onopen = () => {
        attempt = 0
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
        source?.close()
      })

      source.onerror = () => {
        if (disposed) {
          return
        }
        source?.close()
        attempt += 1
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
```

- [ ] **Step 5: 写时间线与日志面板**

`web/src/components/build/StageTimeline.tsx`：

```tsx
import { STAGE_LABEL, STAGE_ORDER, type StageResponse, type StageStatus, type StageType } from '../../api/types'
import { cn } from '../../lib/cn'
import { formatStageDuration } from '../../lib/format'
import { StatusBadge } from './StatusBadge'

const STATUS_DOT: Record<StageStatus, string> = {
  PENDING: 'bg-slate-700',
  RUNNING: 'bg-sky-400 animate-pulse',
  SUCCESS: 'bg-emerald-500',
  FAILED: 'bg-rose-500',
  SKIPPED: 'bg-slate-600',
  WARNING: 'bg-amber-400',
  CANCELLED: 'bg-slate-500',
}

const PLACEHOLDER = (stage: StageType): StageResponse => ({
  stage,
  status: 'PENDING',
  exitCode: null,
  message: null,
  startedAt: null,
  finishedAt: null,
})

export function StageTimeline({
  stages,
  currentStage,
}: {
  stages: StageResponse[]
  currentStage?: StageType | null
}) {
  const byType = new Map<StageType, StageResponse>(stages.map((stage) => [stage.stage, stage]))

  return (
    <ol className="space-y-1" data-testid="stage-timeline">
      {STAGE_ORDER.map((type, index) => {
        const stage = byType.get(type) ?? PLACEHOLDER(type)
        const isCurrent = stage.stage === currentStage
        return (
          <li
            key={type}
            className={cn(
              'rounded-lg border px-3 py-2',
              isCurrent ? 'border-sky-700/70 bg-sky-950/30' : 'border-slate-800 bg-slate-900/40',
            )}
          >
            <div className="flex items-center gap-2">
              <span className={cn('h-2 w-2 shrink-0 rounded-full', STATUS_DOT[stage.status])} />
              <span className="w-4 text-[11px] text-slate-600">{index + 1}</span>
              <span className="text-sm text-slate-200">{STAGE_LABEL[type]}</span>
              <span className="font-mono text-[10px] text-slate-600">{type}</span>
              <span className="ml-auto">
                <StatusBadge status={stage.status} />
              </span>
            </div>
            <div className="mt-1 flex items-center gap-3 pl-8 text-[11px] text-slate-500">
              <span>耗时 {formatStageDuration(stage.startedAt, stage.finishedAt)}</span>
              {stage.exitCode !== null ? <span>退出码 {stage.exitCode}</span> : null}
            </div>
            {stage.message && (stage.status === 'FAILED' || stage.status === 'WARNING') ? (
              <p
                className={cn(
                  'mt-1 max-h-24 overflow-auto whitespace-pre-wrap break-all pl-8 text-[11px]',
                  stage.status === 'FAILED' ? 'text-rose-300/90' : 'text-amber-300/90',
                )}
              >
                {stage.message}
              </p>
            ) : null}
          </li>
        )
      })}
    </ol>
  )
}
```

`web/src/components/build/LogPanel.tsx`：

```tsx
import { Download, Search } from 'lucide-react'
import { useLayoutEffect, useRef, useState } from 'react'
import { cn } from '../../lib/cn'

const RENDER_LIMIT = 5000

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

function highlight(line: string, query: string) {
  if (!query) {
    return line
  }
  const parts = line.split(new RegExp(`(${escapeRegExp(query)})`, 'ig'))
  const lowered = query.toLowerCase()
  return parts.map((part, index) =>
    part.toLowerCase() === lowered ? (
      <mark key={index} className="rounded bg-amber-400/30 px-0.5 text-amber-100">
        {part}
      </mark>
    ) : (
      <span key={index}>{part}</span>
    ),
  )
}

export function LogPanel({
  lines,
  downloadUrl,
  heightClass = 'h-[70vh]',
}: {
  lines: string[]
  downloadUrl: string
  heightClass?: string
}) {
  const [query, setQuery] = useState('')
  const [follow, setFollow] = useState(true)
  const boxRef = useRef<HTMLDivElement>(null)

  const visible = lines.length > RENDER_LIMIT ? lines.slice(-RENDER_LIMIT) : lines
  const matches = query ? visible.filter((line) => line.toLowerCase().includes(query.toLowerCase())).length : 0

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
    <div className="flex min-h-0 flex-col overflow-hidden rounded-xl border border-slate-800 bg-slate-950">
      <div className="flex items-center gap-2 border-b border-slate-800 px-3 py-2">
        <Search className="h-4 w-4 shrink-0 text-slate-600" />
        <input
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          placeholder="搜索日志（命中高亮）"
          aria-label="搜索日志"
          className="w-44 bg-transparent text-xs text-slate-200 outline-none placeholder:text-slate-600"
        />
        {query ? <span className="text-[11px] text-slate-500">{matches} 行命中</span> : null}
        <label className="ml-auto flex items-center gap-1.5 text-[11px] text-slate-400">
          <input
            type="checkbox"
            checked={follow}
            onChange={(event) => setFollow(event.target.checked)}
          />
          自动跟随
        </label>
        <a
          href={downloadUrl}
          className="flex items-center gap-1 rounded px-1.5 py-1 text-[11px] text-slate-400 hover:bg-slate-800 hover:text-slate-200"
        >
          <Download className="h-3.5 w-3.5" />
          下载
        </a>
      </div>

      <div
        ref={boxRef}
        onScroll={onScroll}
        className={cn('min-h-0 flex-1 overflow-auto p-3 font-mono text-[11px] leading-5 text-slate-300', heightClass)}
      >
        {visible.length === 0 ? (
          <p className="text-slate-600">等待日志…</p>
        ) : (
          visible.map((line, index) => (
            <div key={index} className="whitespace-pre-wrap break-all">
              {highlight(line, query)}
            </div>
          ))
        )}
      </div>

      {lines.length > RENDER_LIMIT ? (
        <p className="border-t border-slate-800 px-3 py-1 text-[10px] text-slate-600">
          仅渲染最近 {RENDER_LIMIT} 行，完整内容请下载
        </p>
      ) : null}
    </div>
  )
}
```

- [ ] **Step 6: 写构建历史、部署记录与构建详情页**

`web/src/pages/ProjectBuildsPage.tsx`：

```tsx
import { Play } from 'lucide-react'
import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { StatusBadge } from '../components/build/StatusBadge'
import { Button } from '../components/ui/Button'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { formatDateTime, formatDuration } from '../lib/format'

export function ProjectBuildsPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error, reload } = useAsync(() => api.builds.list(projectId, 0, 50), [projectId])
  const [actionError, setActionError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const trigger = async () => {
    setBusy(true)
    setActionError(null)
    try {
      await api.projects.startBuild(projectId)
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return (
    <Card
      title="构建历史"
      description="最近 50 条；点击进入构建详情看阶段与实时日志"
      actions={
        <Button variant="primary" onClick={trigger} disabled={busy}>
          <Play className="h-4 w-4" />
          用当前分支构建
        </Button>
      }
    >
      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}
      {actionError ? <p className="text-sm text-rose-400">{actionError}</p> : null}

      {data && data.content.length === 0 ? <EmptyState title="还没有构建" hint="点右上角触发第一次构建" /> : null}

      {data && data.content.length > 0 ? (
        <table className="w-full text-left text-xs">
          <thead className="text-slate-500">
            <tr>
              <th className="py-1.5 font-medium">构建</th>
              <th className="py-1.5 font-medium">状态</th>
              <th className="py-1.5 font-medium">分支 / 提交</th>
              <th className="py-1.5 font-medium">tag</th>
              <th className="py-1.5 font-medium">耗时</th>
              <th className="py-1.5 font-medium">开始时间</th>
            </tr>
          </thead>
          <tbody className="text-slate-300">
            {data.content.map((build) => (
              <tr key={build.id} className="border-t border-slate-800 hover:bg-slate-900/60">
                <td className="py-1.5">
                  <Link to={`/projects/${projectId}/builds/${build.id}`} className="font-mono text-sky-400 hover:text-sky-300">
                    #{build.buildNo}
                  </Link>
                </td>
                <td className="py-1.5">
                  <StatusBadge status={build.status} />
                </td>
                <td className="py-1.5">
                  <span className="font-mono text-[11px] text-slate-400">{build.branch ?? '—'}</span>
                  <span className="ml-2 truncate text-slate-500">{build.commitSubject ?? ''}</span>
                </td>
                <td className="py-1.5 font-mono text-[11px] text-slate-400">{build.tagName ?? '—'}</td>
                <td className="py-1.5 text-slate-500">{formatDuration(build.durationMs)}</td>
                <td className="py-1.5 text-slate-500">{formatDateTime(build.startedAt)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </Card>
  )
}
```

`web/src/pages/ProjectDeploysPage.tsx`：

```tsx
import { useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import { Badge } from '../components/ui/Badge'
import { Card } from '../components/ui/Card'
import { EmptyState } from '../components/ui/EmptyState'
import { Spinner } from '../components/ui/Spinner'
import { useAsync } from '../hooks/useAsync'
import { formatDateTime } from '../lib/format'

export function ProjectDeploysPage() {
  const projectId = Number(useParams().projectId)
  const { data, loading, error } = useAsync(() => api.projects.deploys(projectId), [projectId])

  return (
    <Card title="部署记录" description="部署目录不会被构建清理；失败不自动回滚，可重新部署历史镜像">
      {loading ? <Spinner /> : null}
      {error ? <p className="text-sm text-rose-400">{errorMessage(error)}</p> : null}
      {data && data.length === 0 ? <EmptyState title="还没有部署记录" /> : null}
      {data && data.length > 0 ? (
        <table className="w-full text-left text-xs">
          <thead className="text-slate-500">
            <tr>
              <th className="py-1.5 font-medium">时间</th>
              <th className="py-1.5 font-medium">构建</th>
              <th className="py-1.5 font-medium">镜像</th>
              <th className="py-1.5 font-medium">状态</th>
              <th className="py-1.5 font-medium">消息</th>
            </tr>
          </thead>
          <tbody className="text-slate-300">
            {data.map((record) => (
              <tr key={record.id} className="border-t border-slate-800">
                <td className="py-1.5 text-slate-500">{formatDateTime(record.createdAt)}</td>
                <td className="py-1.5 font-mono text-[11px]">build#{record.buildId}</td>
                <td className="max-w-[280px] truncate py-1.5 font-mono text-[11px] text-slate-400">
                  {record.imageRef}
                </td>
                <td className="py-1.5">
                  <Badge tone={record.status === 'SUCCESS' ? 'success' : 'warning'}>{record.status}</Badge>
                </td>
                <td className="max-w-[240px] truncate py-1.5 text-slate-500">{record.message ?? '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : null}
    </Card>
  )
}
```

`web/src/pages/BuildDetailPage.tsx`：

```tsx
import { Ban, RefreshCw, RotateCcw, Rocket } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { errorMessage } from '../api/client'
import { api } from '../api/endpoints'
import type { BuildResponse, BuildStatus } from '../api/types'
import { LogPanel } from '../components/build/LogPanel'
import { StageTimeline } from '../components/build/StageTimeline'
import { StatusBadge } from '../components/build/StatusBadge'
import { Button } from '../components/ui/Button'
import { Spinner } from '../components/ui/Spinner'
import { useBuildStream } from '../hooks/useEventSource'
import { useAsync } from '../hooks/useAsync'
import { type LogState, applyLogEvent, emptyLog, isTerminal, upsertStage } from '../lib/build'
import { formatDateTime, formatDuration } from '../lib/format'

export function BuildDetailPage() {
  const params = useParams()
  const projectId = Number(params.projectId)
  const buildId = Number(params.buildId)
  const { data, loading, error, reload } = useAsync(() => api.builds.get(buildId), [buildId])
  const [build, setBuild] = useState<BuildResponse | null>(null)
  const [log, setLog] = useState<LogState>(emptyLog)
  const logRef = useRef<LogState>(emptyLog)
  const [actionError, setActionError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const loadedFor = useRef<number | null>(null)

  useEffect(() => {
    if (!data) {
      return
    }
    setBuild(data)
    // 只在首次载入（或切换构建）时清空日志；
    // 终态后 reload() 拿 final 字段时不能把已经收到的日志抹掉
    if (loadedFor.current !== data.id) {
      loadedFor.current = data.id
      logRef.current = emptyLog
      setLog(emptyLog)
    }
  }, [data])

  const active = build !== null && !isTerminal(build.status)

  useBuildStream(buildId, {
    active,
    getOffset: () => logRef.current.offset,
    onLog: (payload) => {
      const next = applyLogEvent(logRef.current, payload)
      logRef.current = next
      setLog(next)
    },
    onStage: (payload) => {
      setBuild((current) =>
        current ? { ...current, stages: upsertStage(current.stages, payload) } : current,
      )
    },
    onStatus: (payload) => {
      setBuild((current) => (current ? { ...current, status: payload.status as BuildStatus } : current))
      // 终态后重新拉一次，拿到 finishedAt / durationMs / 最终阶段
      reload()
    },
  })

  const runAction = async (action: () => Promise<unknown>) => {
    setBusy(true)
    setActionError(null)
    try {
      await action()
      reload()
    } catch (reason) {
      setActionError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  if (loading && !build) {
    return <Spinner />
  }
  if (error && !build) {
    return <p className="text-sm text-rose-400">{errorMessage(error)}</p>
  }
  if (!build) {
    return null
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-3">
        <Link to={`/projects/${projectId}/builds`} className="text-xs text-slate-500 hover:text-slate-300">
          ← 构建历史
        </Link>
        <h1 className="font-mono text-lg font-semibold text-slate-100">#{build.buildNo}</h1>
        <StatusBadge status={build.status} />
        <span className="text-xs text-slate-500">
          {build.triggerType === 'WEBHOOK' ? 'Webhook 触发' : '手动触发'}
          {build.triggerBy ? ` · ${build.triggerBy}` : ''}
        </span>
        <span className="text-xs text-slate-500">耗时 {formatDuration(build.durationMs)}</span>

        <div className="ml-auto flex gap-2">
          <Button
            onClick={() => runAction(() => api.builds.cancel(buildId))}
            disabled={busy || isTerminal(build.status)}
            variant="danger"
          >
            <Ban className="h-4 w-4" />
            取消
          </Button>
          <Button onClick={() => runAction(() => api.builds.retag(buildId))} disabled={busy || !build.tagName}>
            <RotateCcw className="h-4 w-4" />
            重推 tag
          </Button>
          <Button
            onClick={() => runAction(() => api.projects.redeploy(projectId, buildId))}
            disabled={busy || !build.imageRef}
          >
            <Rocket className="h-4 w-4" />
            重新部署
          </Button>
          <Button variant="ghost" onClick={reload} aria-label="刷新构建">
            <RefreshCw className="h-4 w-4" />
          </Button>
        </div>
      </div>

      {actionError ? <p className="text-sm text-rose-400">{actionError}</p> : null}

      <dl className="grid grid-cols-2 gap-x-6 gap-y-1 rounded-lg border border-slate-800 bg-slate-900/40 px-4 py-3 text-xs md:grid-cols-4">
        <Meta label="分支" value={build.branch ?? '—'} mono />
        <Meta label="提交" value={build.commitSha ? build.commitSha.slice(0, 8) : '—'} mono />
        <Meta label="git tag" value={build.tagName ?? '—'} mono />
        <Meta label="镜像" value={build.imageRef ?? '—'} mono />
        <Meta label="pom 版本" value={build.pomVersion ?? '—'} mono />
        <Meta label="开始" value={formatDateTime(build.startedAt)} />
        <Meta label="结束" value={formatDateTime(build.finishedAt)} />
        <Meta label="错误阶段" value={build.errorStage ?? '—'} mono />
        {build.errorMessage ? (
          <div className="col-span-2 md:col-span-4">
            <dt className="text-slate-500">错误</dt>
            <dd className="mt-0.5 whitespace-pre-wrap break-all text-rose-300">{build.errorMessage}</dd>
          </div>
        ) : null}
      </dl>

      <div className="grid gap-4 lg:grid-cols-[360px_minmax(0,1fr)]">
        <StageTimeline stages={build.stages} currentStage={build.currentStage} />
        <LogPanel lines={log.lines} downloadUrl={api.builds.logUrl(buildId)} />
      </div>
    </div>
  )
}

function Meta({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="flex min-w-0 gap-2 border-b border-slate-900 py-1">
      <dt className="w-20 shrink-0 text-slate-500">{label}</dt>
      <dd className={`min-w-0 flex-1 truncate ${mono ? 'font-mono text-slate-300' : 'text-slate-300'}`} title={value}>
        {value}
      </dd>
    </div>
  )
}
```

- [ ] **Step 7: 接路由**

`web/src/App.tsx` 最终形态（同时删除 `ComingSoonPage` 的两条占位路由）：

```tsx
import { Navigate, Route, Routes } from 'react-router-dom'
import { AppShell } from './components/layout/AppShell'
import { BuildDetailPage } from './pages/BuildDetailPage'
import { GlobalSettingsPage } from './pages/GlobalSettingsPage'
import { NotFoundPage } from './pages/NotFoundPage'
import { ProjectBuildsPage } from './pages/ProjectBuildsPage'
import { ProjectConfigOutputsPage } from './pages/ProjectConfigOutputsPage'
import { ProjectDeploysPage } from './pages/ProjectDeploysPage'
import { ProjectLayout } from './pages/ProjectLayout'
import { ProjectsPage } from './pages/ProjectsPage'
import { ProjectSettingsPage } from './pages/ProjectSettingsPage'
import { ProjectVariablesPage } from './pages/ProjectVariablesPage'

export default function App() {
  return (
    <Routes>
      <Route element={<AppShell />}>
        <Route index element={<Navigate to="/projects" replace />} />
        <Route path="/projects" element={<ProjectsPage />} />
        <Route path="/projects/:projectId" element={<ProjectLayout />}>
          <Route index element={<Navigate to="settings" replace />} />
          <Route path="settings" element={<ProjectSettingsPage />} />
          <Route path="variables" element={<ProjectVariablesPage />} />
          <Route path="config-outputs" element={<ProjectConfigOutputsPage />} />
          <Route path="builds" element={<ProjectBuildsPage />} />
          <Route path="deploys" element={<ProjectDeploysPage />} />
        </Route>
        <Route path="/projects/:projectId/builds/:buildId" element={<BuildDetailPage />} />
        <Route path="/settings" element={<GlobalSettingsPage />} />
        <Route path="*" element={<NotFoundPage />} />
      </Route>
    </Routes>
  )
}
```

- [ ] **Step 8: 运行确认通过**

Run: `cd web && npm test`
Expected: PASS（build 8 个 + StageTimeline 3 个 + useBuildStream 4 个）

Run: `cd web && npm run typecheck`
Expected: 无错误

- [ ] **Step 9: Commit**

```bash
git add web/src
git commit -m "feat: 构建详情页、阶段时间线与 SSE 增量日志"
```

---

### Task 8: 生产构建接入 Maven、nginx 与交付验证

**Files:**
- Create: `web/vite.config.test.ts`
- Modify: `backend/pom.xml`（新增 `frontend` profile）
- Create: `backend/src/main/java/com/local/cicd/web/SpaForwardController.java`
- Create: `ops/nginx/cicd.conf`
- Create: `ops/systemd/cicd.service`
- Create: `ops/cicd.env.example`
- Create: `.gitignore`
- Delete: `web/src/pages/ComingSoonPage.tsx`（已无引用）
- Test: `web/vite.config.test.ts`

**Interfaces:**
- Consumes: `web/dist`（`npm run build` 产物）、`backend/pom.xml`
- Produces: `./mvnw -Pfrontend package` 产出含前端的单 jar；`ops/nginx/cicd.conf` 可 `nginx -t` 通过

- [ ] **Step 1: 写构建落点守卫测试**

`web/vite.config.test.ts`：

```ts
import { describe, expect, it } from 'vitest'
import type { UserConfig } from 'vite'
import config from './vite.config'

const resolved = config as UserConfig
const outDir = String(resolved.build?.outDir ?? '').replace(/\\/g, '/')
const proxy = resolved.server?.proxy?.['/api']

describe('vite 构建配置', () => {
  it('产物落到后端静态目录，且随构建清空', () => {
    expect(outDir.endsWith('backend/src/main/resources/static')).toBe(true)
    expect(resolved.build?.emptyOutDir).toBe(true)
  })

  it('开发代理把 /api 指向 8080', () => {
    expect(typeof proxy === 'object' && proxy !== null ? String(proxy.target) : '').toBe(
      'http://localhost:8080',
    )
  })
})
```

- [ ] **Step 2: 运行确认通过（守卫测试锁死当前配置）**

Run: `cd web && npm test -- vite.config`
Expected: PASS（2 个用例）。若失败，说明前面把 `outDir` / `emptyOutDir` / proxy 写歪了，先修正 `vite.config.ts`。

- [ ] **Step 3: 给后端加 `frontend` profile**

在 `backend/pom.xml` 的 `</build>` 之后、`</project>` 之前加入：

```xml
  <profiles>
    <profile>
      <id>frontend</id>
      <build>
        <plugins>
          <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-enforcer-plugin</artifactId>
            <executions>
              <execution>
                <id>require-frontend-dist</id>
                <phase>validate</phase>
                <goals>
                  <goal>enforce</goal>
                </goals>
                <configuration>
                  <rules>
                    <requireFilesExist>
                      <files>
                        <file>${project.basedir}/../web/dist/index.html</file>
                      </files>
                    </requireFilesExist>
                  </rules>
                </configuration>
              </execution>
            </executions>
          </plugin>
          <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-resources-plugin</artifactId>
            <executions>
              <execution>
                <id>copy-frontend</id>
                <phase>process-resources</phase>
                <goals>
                  <goal>copy-resources</goal>
                </goals>
                <configuration>
                  <outputDirectory>${project.build.outputDirectory}/static</outputDirectory>
                  <overwrite>true</overwrite>
                  <resources>
                    <resource>
                      <directory>${project.basedir}/../web/dist</directory>
                      <filtering>false</filtering>
                    </resource>
                  </resources>
                </configuration>
              </execution>
            </executions>
          </plugin>
        </plugins>
      </build>
    </profile>
  </profiles>
```

**决策：选 `maven-resources-plugin` 复制 `web/dist`，不引入 `frontend-maven-plugin`。**

- `frontend-maven-plugin` 会在构建时下载 Node，内网/离线环境容易失败，且与"Node 20+ 人工可控"冲突
- 代价是两步构建，命令写死为：`cd web && npm ci && npm run build && cd ../backend && ./mvnw -Pfrontend clean package`
- profile 隔离保证：不带 `-Pfrontend` 时后端构建行为不变（M1–M6 的测试与 CI 不受影响），此时 jar 内没有前端页面
- `web/dist/index.html` 缺失时，`maven-enforcer-plugin` 会在 `validate` 阶段失败，错误信息里直接给出缺失路径；这比"打出一个没有页面的 jar"安全

- [ ] **Step 4: 加 SPA 深链接回退**

前端用 `BrowserRouter`，刷新 `/projects/1/builds` 需要后端把非 `/api` 路径回 `index.html`。

`backend/src/main/java/com/local/cicd/web/SpaForwardController.java`：

```java
package com.local.cicd.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 前端 BrowserRouter 的深链接回退。
 * 只列前端真实存在的前缀，避免误吞 /api 或 actuator 路径。
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/", "/projects", "/projects/**", "/settings"})
    public String index() {
        return "forward:/index.html";
    }
}
```

注意：`/projects/**` 会同时匹配前端路由与任何未来以 `/projects` 开头的 API；后端 API 全部在 `/api` 下，所以安全。若后续新增 `/api` 之外的 REST 路径，必须在这里排除。

- [ ] **Step 5: 写 nginx 反代示例**

`ops/nginx/cicd.conf`：

```nginx
# 自托管 CI/CD 平台反代。
# 认证由前置统一认证（SSO / oauth2-proxy）负责，本文件用 auth_request 演示。
# 关键点：/api/webhooks/ 必须跳过认证，靠 webhook 自身 token / GitHub HMAC 自证。

upstream cicd_backend {
    server 127.0.0.1:8080;
    keepalive 16;
}

server {
    listen 80;
    server_name cicd.internal.example.com;
    client_max_body_size 10m;

    # 前置认证检查端点：替换成你们的 SSO 校验地址
    location = /_auth {
        internal;
        proxy_pass http://sso-gateway/verify;
        proxy_pass_request_body off;
        proxy_set_header Content-Length "";
        proxy_set_header X-Original-URI $request_uri;
    }

    # 1) webhook：不写 auth_request，等于跳过统一认证。
    #    这里也不透传任何认证头，避免把内部身份带给外部调用方。
    location ^~ /api/webhooks/ {
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_pass http://cicd_backend;
    }

    # 2) SSE：必须关缓冲，否则日志不会逐行吐出
    location ^~ /api/builds/ {
        auth_request /_auth;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 3600s;
        proxy_send_timeout 3600s;
        proxy_pass http://cicd_backend;
    }

    # 3) 其余接口与页面
    location / {
        auth_request /_auth;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 120s;
        proxy_pass http://cicd_backend;
    }

    gzip on;
    gzip_types text/css application/javascript application/json text/plain;
}
```

要点说明（写进交付文档，不要省）：

- `auth_request` 只能在 location 里开，不能继承后关闭。所以先写 webhook 的 location 且**不写** `auth_request`，而不是在 server 级开再想关
- `^~ /api/webhooks/` 的优先级高于 `/api/`，前缀匹配一旦命中就不再走正则
- SSE 的 `proxy_buffering off` + 长 `proxy_read_timeout` 缺一不可，否则日志会攒到最后一次性出现（或直接 504）
- 平台自身不验登录，只信 nginx 注入的身份头；除 webhook 外所有路径都必须过 `auth_request`

- [ ] **Step 6: 写 systemd 与环境变量样例**

`ops/systemd/cicd.service`：

```ini
[Unit]
Description=CICD 自托管流水线
After=network-online.target docker.service
Wants=network-online.target

[Service]
Type=simple
User=cicd
Group=cicd
WorkingDirectory=/opt/cicd
EnvironmentFile=/etc/cicd/cicd.env
ExecStart=/usr/bin/java -XX:MaxRAMPercentage=70 -jar /opt/cicd/cicd.jar
Restart=on-failure
RestartSec=5
SuccessExitStatus=143
# 只读系统，运行期只写 CICD_HOME
NoNewPrivileges=true
PrivateTmp=true

[Install]
WantedBy=multi-user.target
```

`ops/cicd.env.example`：

```bash
# 复制到 /etc/cicd/cicd.env，权限 600，属主 root
CICD_HOME=/var/lib/cicd
# base64 编码的 32 字节密钥；缺失会启动失败（不要因为内网就留空）
CICD_SECRET_KEY=
CICD_TAG_TIMEZONE=Asia/Shanghai
CICD_MAX_CONCURRENT_BUILDS=2
CICD_LOG_RETENTION_DAYS=30
CICD_WORKSPACE_RETENTION=5
CICD_SERVER_BASE_URL=https://cicd.internal.example.com

SPRING_DATASOURCE_URL=jdbc:mysql://db.internal:3306/cicd?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
SPRING_DATASOURCE_USERNAME=cicd
SPRING_DATASOURCE_PASSWORD=

# 运行平台自带 Docker 构建，需要能访问宿主 daemon
DOCKER_HOST=unix:///var/run/docker.sock
```

`CICD_HOME` 必须落在 `/opt/cicd` 之外（示例用 `/var/lib/cicd`），否则重新解包 jar 会误删部署目录。

- [ ] **Step 7: .gitignore 与清理占位页**

仓库根 `.gitignore`：

```
# 后端
backend/target/
backend/src/main/resources/static/

# 前端
web/node_modules/
web/dist/
web/coverage/

# 本地数据
data/
*.log
```

删除 `web/src/pages/ComingSoonPage.tsx`（Task 7 已把两条占位路由换成真实页面），并确认 `grep -r ComingSoonPage web/src` 无结果。

- [ ] **Step 8: 端到端构建与验证**

Run:

```bash
cd web && npm ci && npm run build
```

Expected: `web/dist/index.html` 与 `web/dist/assets/*` 存在；`backend/src/main/resources/static` 被清空后重写

Run:

```bash
cd backend && ./mvnw -Pfrontend -DskipTests clean package
```

Expected: `BUILD SUCCESS`

Run:

```bash
jar tf backend/target/cicd-0.1.0-SNAPSHOT.jar | grep -E "BOOT-INF/classes/static/(index.html|assets/)"
```

Expected: 至少列出 `BOOT-INF/classes/static/index.html` 与一个 `assets/*.js`

Run（本地冒烟，Windows 用 PowerShell 设置环境变量）：

```powershell
$env:CICD_SECRET_KEY="<base64 32 字节>"
java -jar backend/target/cicd-0.1.0-SNAPSHOT.jar
```

```bash
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/                  # 200
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/projects/1/settings  # 200（SPA 回退）
curl -s http://localhost:8080/api/projects | head -c 120                        # JSON 数组
```

Run（nginx 语法检查，需在目标 Linux 机器上）：

```bash
sudo nginx -t -c /etc/nginx/nginx.conf
```

Expected: `syntax is ok` / `test is successful`

- [ ] **Step 9: 全量回归**

Run: `cd web && npm test && npm run typecheck`
Expected: 全部 PASS，无 TS 错误

Run: `cd backend && ./mvnw -q test`
Expected: 全绿（M1–M6 用例不受影响；`-Pfrontend` 未激活时后端行为不变）

- [ ] **Step 10: Commit**

```bash
git add web/vite.config.test.ts backend/pom.xml backend/src/main/java/com/local/cicd/web \
        ops .gitignore
git rm web/src/pages/ComingSoonPage.tsx
git commit -m "feat: 前端产物接入单 jar，补 nginx 反代与 systemd 交付"
```

---

## 验收清单

- [ ] `cd web && npm ci && npm test` 全绿；`npm run typecheck` 无错误
- [ ] `npm run build` 产物落在 `backend/src/main/resources/static`，且 `emptyOutDir` 生效（旧 hash 资源不残留）
- [ ] 开发态 `npm run dev` 下 `/api/*` 被代理到 `localhost:8080`，页面无跨域报错
- [ ] 项目列表卡片显示最近构建状态、`#buildNo`、镜像 tag、最后部署时间；无构建时显示"还没有构建"
- [ ] 新建项目只需名称 + 仓库地址即可创建，其余字段保持 `null`
- [ ] 设置页每个可约定字段的空输入框 placeholder 与 `AGENTS.md` 约定表一致（分支 `main`、构建命令 `mvn -B -DskipTests clean package`、产物 `target/*.jar`、Dockerfile `Dockerfile`、compose `docker-compose.yml`、环境 `prod`）
- [ ] 设置页留空提交的请求体里对应字段为 `null`，不是 `""`，也不是 placeholder 的值
- [ ] 设置页切换 Dockerfile / compose 到 REPO 时，不会把旧的覆盖内容写回库
- [ ] 变量表支持敏感开关；敏感变量的值在列表里显示 `********`
- [ ] 逐行粘贴导入能跳过空行与注释、支持 `export` 前缀与成对引号、非法 key 报行号、重复 key 后者覆盖
- [ ] 配置输出按 `DEPLOY` / `BUILD` 分组展示，`BUILD` 组有独立的生效时机说明
- [ ] 解析预览抽屉展示最终设置、工作区/部署/日志模板路径、镜像地址、渲染后的 `.env` 与 yml；敏感值为 `********`
- [ ] 预览返回 `RENDER_FAILED` 时展示后端消息与排查提示，不显示空白
- [ ] 构建详情左侧固定 7 个阶段（缺失按"待执行"补齐），显示状态、耗时、退出码、失败消息
- [ ] 日志面板按 offset 增量拼接，断线重连后不出现重复行（offset 回退的帧被丢弃）
- [ ] 日志面板支持自动跟随开关（手动上滚自动暂停）、搜索高亮与命中行数、下载
- [ ] 收到 `status` 终态事件后 SSE 连接关闭、不再重连，并重新拉取构建详情补齐耗时
- [ ] `/api/builds/{id}/log` 下载内容为脱敏后的文本
- [ ] `./mvnw -Pfrontend clean package` 产出的 jar 内包含 `BOOT-INF/classes/static/index.html`
- [ ] 不带 `-Pfrontend` 时后端构建与测试行为不变
- [ ] 刷新 `/projects/{id}/settings` 返回页面而不是 404（SPA 回退）
- [ ] nginx 配置中 `/api/webhooks/` 未挂 `auth_request`，其余 location 都挂了
- [ ] SSE 路径配置了 `proxy_buffering off` 与长 `proxy_read_timeout`
- [ ] `ops/cicd.env.example` 中 `CICD_HOME` 不在 jar 所在目录

## 本阶段的范围裁剪

- **全局设置只做 Git 凭证与镜像仓库**：`GET/PUT /api/settings` 的 `SettingsResponse` 字段未在共享契约固定（契约 §7 列的是 `application.yml` 配置项，不是 REST DTO），M7 不猜字段，并发/保留策略的编辑界面留到字段定稿后。
- **不做「概览」Tab**：项目列表卡片已承载最近构建、镜像 tag、最后部署时间，重复页面没有价值。
- **构建历史不分页**：只取第一页 50 条，MVP 单团队够用；接口本身支持 `page/size`，后续接分页只需改一行。
- **日志不做虚拟滚动**：超过 5000 行只渲染尾部并提示下载，避免引入虚拟列表依赖；mvn 全量日志本来就应该看文件。
- **不做 webhook URL 展示与复制**：token 由 M6 生成、没有在共享契约里暴露读取接口，前端不拼接猜测格式。
- **重跑只支持「用默认分支重新构建」**：`POST /builds` 的 `branch/commit` 参数保留，但 UI 不提供历史 commit 输入框（重跑语义在 M3/M6 已定，前端不重复实现）。
- **部署记录只读**：没有回滚按钮、没有「重新部署」的行内入口（构建详情页有），符合"部署失败不自动回滚"的决策。
- **无主题切换、无移动端优化**：控制台按 ≥1024px 桌面使用；窄屏可滚动可用但不做专门布局。
- **不做 Playwright/E2E**：M7 的验收靠 Vitest 组件测试 + 手工冒烟（`curl` 三条 + 一次真实构建），E2E 留到平台稳定后。
- **不实现登录/登出**：认证完全由 nginx 前置承担，前端不发送身份头、不处理 401 跳转。
