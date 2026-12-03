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
