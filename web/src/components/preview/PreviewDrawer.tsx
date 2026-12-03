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
    <div className="fixed inset-0 z-40 flex justify-end bg-ink/40" onClick={onClose} role="presentation">
      <aside
        role="dialog"
        aria-modal="true"
        aria-label="解析预览"
        className="flex h-full w-full max-w-6xl flex-col border-l border-ink bg-paper"
        onClick={(event) => event.stopPropagation()}
      >
        <header className="flex items-center gap-3 border-b border-ink px-4 py-2.5">
          <h2 className="font-display text-[17px] font-semibold tracking-[-0.01em]">解析预览</h2>
          <span className="font-mono text-[10px] text-ink-3">敏感值已由后端脱敏为 ********</span>
          <div className="ml-auto flex items-center gap-1">
            <button
              type="button"
              onClick={reload}
              className="border border-transparent p-1 text-ink-3 hover:border-rule hover:text-ink"
              aria-label="刷新预览"
            >
              <RefreshCw className="h-4 w-4" />
            </button>
            <button
              type="button"
              onClick={onClose}
              className="border border-transparent p-1 text-ink-3 hover:border-rule hover:text-ink"
              aria-label="关闭"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </header>

        <div className="flex-1 overflow-auto">
          {loading ? (
            <p className="px-4 py-3 font-mono text-[11px] text-ink-3">解析中…</p>
          ) : null}
          {error ? (
            <div className="m-4 border border-bad bg-paper-2 p-3 text-xs text-bad">
              <p>{errorMessage(error)}</p>
              {error instanceof ApiError && error.code === 'RENDER_FAILED' ? (
                <p className="mt-1 text-[11px] text-ink-3">
                  渲染失败通常来自变量层级冲突（如 app 与 app.name 同时存在）或模板引用了未定义变量。
                </p>
              ) : null}
            </div>
          ) : null}

          {data ? (
            <div className="grid min-h-full md:grid-cols-[340px_1fr]">
              <div className="space-y-5 border-ink p-4 md:border-r">
                <section>
                  <GroupTitle>最终设置</GroupTitle>
                  <dl className="grid grid-cols-1 gap-x-4 text-xs">
                    <Row label="分支" value={data.settings.branch} mono />
                    <Row label="构建命令" value={data.settings.buildCommand} mono />
                    <Row label="产物" value={data.settings.jarGlob} mono />
                    <Row label="模块" value={data.settings.modulePath ?? '（单模块）'} mono />
                    <Row label="Dockerfile" value={data.settings.dockerfilePath} mono />
                    <Row label="compose" value={data.settings.composeFileName} mono />
                    <Row label="镜像仓库地址" value={data.settings.imageRepo} mono />
                    <Row label="环境" value={data.settings.envName} mono />
                    <Row label="推送 tag" value={data.settings.tagPushEnabled ? '是' : '否'} />
                    <Row label="启用部署" value={data.settings.deployEnabled ? '是' : '否'} />
                    <Row label="工作区" value={`{CICD_HOME}/workspaces/${data.slug}/{buildNo}`} mono />
                    <Row label="部署目录" value={`{CICD_HOME}/deploy/${data.slug}`} mono />
                    <Row label="日志" value={`{CICD_HOME}/logs/${data.slug}/{buildNo}.log`} mono />
                  </dl>
                </section>

                <section>
                  <GroupTitle>变量（脱敏后）</GroupTitle>
                  {data.variables.length === 0 ? (
                    <p className="font-mono text-[11px] text-ink-3">没有变量</p>
                  ) : (
                    <div className="border-t border-rule-2">
                      {data.variables.map((variable) => (
                        <div
                          key={variable.key}
                          className="flex items-baseline gap-2 border-b border-rule-2 py-1"
                        >
                          <span className="min-w-0 flex-1 break-all font-mono text-[11px] text-ink-2">
                            {variable.key}
                          </span>
                          <span className="shrink-0 font-mono text-[11px] text-ink">
                            {variable.value ?? ''}
                          </span>
                          <span className="w-8 shrink-0 text-right font-mono text-[9.5px] text-ink-3">
                            {variable.secret ? '敏感' : ''}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </section>
              </div>

              <div className="min-w-0 space-y-5 bg-term p-4">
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
              </div>
            </div>
          ) : null}
        </div>
      </aside>
    </div>
  )
}

function GroupTitle({ children }: { children: string }) {
  return (
    <h3 className="mb-2 font-mono text-[9.5px] uppercase tracking-[0.16em] text-ink-3">{children}</h3>
  )
}

function Row({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="flex gap-2 border-b border-rule-2 py-1">
      <dt className="w-20 shrink-0 font-mono text-[9.5px] text-ink-3">{label}</dt>
      <dd className={`min-w-0 flex-1 break-all text-[11px] text-ink ${mono ? 'font-mono' : ''}`}>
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
      <h3 className="mb-2 font-mono text-[9.5px] uppercase tracking-[0.16em] text-term-ink/60">
        {title}
      </h3>
      {files.length === 0 ? (
        <p className="font-mono text-[11px] text-term-ink/50">{emptyHint}</p>
      ) : (
        <div className="space-y-3">
          {files.map((file) => (
            <FileBlock
              key={file.name}
              name={file.name}
              targetPath={file.targetPath}
              content={file.content}
            />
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
    <div className="border border-term-line">
      <div className="flex items-center gap-2 border-b border-term-line px-3 py-1.5">
        <span className="font-mono text-[11px] text-term-ink">{name}</span>
        <span className="font-mono text-[10px] text-term-ink/50">{targetPath}</span>
        <button
          type="button"
          onClick={copy}
          className="ml-auto flex items-center gap-1 font-mono text-[10px] text-term-ink/50 hover:text-term-ink"
        >
          <Copy className="h-3 w-3" />
          {copied ? '已复制' : '复制'}
        </button>
      </div>
      <pre className="max-h-72 overflow-auto whitespace-pre p-3 font-mono text-[11px] leading-5 text-term-ink">
        {content}
      </pre>
    </div>
  )
}
