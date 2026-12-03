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
    getByNo: (projectId: number, buildNo: number) =>
      request<BuildResponse>(`/api/projects/${projectId}/builds/${buildNo}`),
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
