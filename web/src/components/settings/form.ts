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
