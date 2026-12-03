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
