import { type FormEvent, useEffect, useState } from 'react'
import type { Credential, Project, ProjectRequest, Registry } from '../../api/types'
import { CONVENTIONS } from '../../lib/conventions'
import { Button } from '../ui/Button'
import { Card } from '../ui/Card'
import { Field } from '../ui/Field'
import { Input, Select, Textarea } from '../ui/Input'
import { type SettingsFormState, type TriState, toFormState, toRequest } from './form'

const TRI_OPTIONS: Array<{ value: TriState; label: string }> = [
  { value: '', label: '约定（默认）' },
  { value: 'true', label: '是' },
  { value: 'false', label: '否' },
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
          <p className="font-mono text-[9.5px] leading-4 text-ink-3 md:col-span-2">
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
                  {option.label}
                </option>
              ))}
            </Select>
          </Field>
          <p className="self-end font-mono text-[9.5px] leading-4 text-ink-3">
            镜像 tag 与 git tag、jar 名复用同一个版本号：
            <code className="text-ink-2">{'v{pomVersion}-{YYMMDD}-{NN}'}</code>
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
                  {option.label}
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
          <p className="font-mono text-[9.5px] leading-4 text-ink-3 md:col-span-2">
            约定部署命令：<code className="text-ink-2">{CONVENTIONS.deployCommand}</code>；部署目录{' '}
            <code className="text-ink-2">{'{CICD_HOME}'}/deploy/{'{slug}'}</code> 永久保留。
          </p>
        </div>
      </Card>

      {error ? <p className="font-mono text-[11px] text-bad">{error}</p> : null}

      <div className="flex items-center gap-3">
        <Button variant="primary" type="submit" disabled={submitting}>
          保存
        </Button>
        <span className="font-mono text-[9.5px] text-ink-3">留空的字段保存为 null，继续跟随约定。</span>
      </div>
    </form>
  )
}
