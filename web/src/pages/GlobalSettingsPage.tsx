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

const TH = 'border-b border-rule py-1.5 pr-3 text-left font-mono text-[8.5px] font-medium uppercase tracking-[0.12em] text-ink-3'
const TD = 'border-b border-rule-2 py-2 pr-3 text-[11px] text-ink-2'
const TD_MONO = 'border-b border-rule-2 py-2 pr-3 font-mono text-[10.5px] text-ink-2'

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
      <div className="flex items-center gap-2.5 font-mono text-[9.5px] uppercase tracking-[0.2em] text-ink-3">
        <span>settings / 全局</span>
        <span className="h-px flex-1 bg-rule" aria-hidden="true" />
      </div>

      <div>
        <h1 className="font-display text-[38px] font-semibold leading-none tracking-[-0.015em]">
          全局设置
        </h1>
        <p className="mt-2 font-mono text-[10.5px] text-ink-3">
          Git 凭证与镜像仓库。敏感值加密入库，接口只回 hasSecret / hasPassword。
        </p>
      </div>

      {error ? <p className="font-mono text-[11px] text-bad">{error}</p> : null}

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
        <table className="mt-4 w-full border-collapse text-left">
          <thead>
            <tr>
              <th className={TH}>名称</th>
              <th className={TH}>类型</th>
              <th className={TH}>用户名</th>
              <th className={TH}>已存密钥</th>
            </tr>
          </thead>
          <tbody>
            {credentials.data?.map((credential) => (
              <tr key={credential.id}>
                <td className={TD}>{credential.name}</td>
                <td className={TD_MONO}>{credential.type}</td>
                <td className={TD}>{credential.username ?? '—'}</td>
                <td className={TD}>{credential.hasSecret ? '是' : '否'}</td>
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
        <table className="mt-4 w-full border-collapse text-left">
          <thead>
            <tr>
              <th className={TH}>名称</th>
              <th className={TH}>Host</th>
              <th className={TH}>命名空间</th>
              <th className={TH}>镜像地址示例</th>
            </tr>
          </thead>
          <tbody>
            {registries.data?.map((registry) => (
              <tr key={registry.id}>
                <td className={TD}>{registry.name}</td>
                <td className={TD_MONO}>{registry.host}</td>
                <td className={TD}>{registry.namespace ?? '—'}</td>
                <td className={TD_MONO}>
                  {`${registry.host}/${registry.namespace ?? '{project}'}/{image}:{tag}`}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </Card>

      <p className="font-mono text-[9.5px] text-ink-3">
        并发数、日志与工作区保留策略见 M3 的全局配置，本页不提供编辑。
      </p>
    </div>
  )
}
