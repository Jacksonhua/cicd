# 项目进度

> 本文件由 `docs/progress.json` 生成，请勿手改。更新进度：编辑 JSON → 运行 `scripts/build-progress.ps1`（Windows）或 `python3 scripts/build-progress.py`（Linux/macOS）。

最后更新：**2026-12-03** · 当前里程碑：**全部里程碑完成（M1–M7）** · 总进度：**58 / 58（100%）**

| 里程碑 | 状态 | 任务 | 测试 | 内容 |
|---|---|---|---|---|
| M1 配置域 | 已完成 | 13 / 13 | 103 | 项目、变量（加密）、四种配置渲染、解析预览、凭证与镜像仓库 |
| M2 执行层与 Git | 已完成 | 7 / 7 | — | 进程执行、git 镜像与克隆、pom 版本解析、tag 序号与推送 |
| M3 构建内核 | 已完成 | 10 / 10 | 237 | 构建状态机、调度、文件日志、SSE、CLONE/BUILD/TAG 三阶段 |
| M4 镜像阶段 | 已完成 | 6 / 6 | 270 | Dockerfile 物化、docker build、login/push（stub 测试） |
| M5 部署阶段 | 已完成 | 7 / 7 | 322 | 配置落盘、compose 校验与启动、部署记录与历史镜像重部署 |
| M6 Webhook 与运维 | 已完成 | 7 / 7 | 388 | 签名验签、投递去重、重推 tag、清理策略、全局设置 |
| M7 前端与交付 | 已完成 | 8 / 8 | 388 | React 控制台、SSE 日志、单 jar 发布与 nginx |

## M1 配置域 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | 骨架与 H2 基座 | 已完成 | `89d2caa f0579f0` | prod 驱动继承、surefire 默认模式 |
| 2 | 双份 DDL + 一致性守卫 | 已完成 | `6c4823a b842bb0 3fc41b7` | 守卫曾空转绿，已补非空断言与反向验证 |
| 3 | AES-GCM 加密与脱敏 | 已完成 | `95a5195 606c146` | 测试密钥 35→32 字节，严格校验 |
| 4 | 统一错误契约 | 已完成 | `b078ded 2d1576c 0f44d0c fbe4a9f` | 框架 4xx 全家族映射，500 不泄漏；4 轮 |
| 5 | slug 与路径防护 | 已完成 | `9b79403 64e7211` | code point 截断、跨平台绝对路径 |
| 6 | 项目 CRUD | 已完成 | `240e94c 6f0dd3a` | slug 去重、引用校验、测试清库前移 |
| 7 | 约定解析器 | 已完成 | `aa4986b b3d21a0` | 空白统一为 null，registry host 规范化 |
| 8 | 变量表 | 已完成 | `4a136bb 2a2042d` | 拒绝 ******** 回传，列表不解密敏感值 |
| 9 | 四种渲染器 | 已完成 | `1422eea e1fd74f` | $ 转义、properties 首空格、yml 层级冲突 |
| 10 | 配置输出 CRUD | 已完成 | `5a0b7dc e50a1bc` | 重名 409，CUSTOM 模板单向清空 |
| 11 | 解析预览 | 已完成 | `9bec97b 02db88b` | 掩码先于渲染；脱敏值按格式带引号 |
| 12 | 凭证与镜像仓库 | 已完成 | `d427d79 49a838b` | secret_enc 改 TEXT（RSA-2048 装不下）；409 冲突 |
| 13 | 回归与 demo | 已完成 | `c99069b c4f79f4 5f83aa7` | 103 测试；H2 与 MySQL 双路径实跑 |

## M2 执行层与 Git 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | 命令执行层 | 已完成 | `8f5bf8f 477aaaf dbd9b03` | 超时有界、快照杀树、argv/env 脱敏 |
| 2 | 工具路径解析 | 已完成 | `847e592 1317d23` | trim/mvn 回退有断言；Platform；Windows .cmd 显式包装 |
| 3 | Maven 版本解析 | 已完成 | `f80ca38 bc482a1` | project 版本优先于 parent，空版本失败，XXE 禁用 |
| 4 | tag 名与序号 | 已完成 | `2f8474c 00f316e` | 单事务读+插避免间隙锁；只重试主键冲突 |
| 5 | 凭据与 git 工作区 | 已完成 | `aa18987 27adaee 4b1127a` | 显式 ref 不回落；输出/argv 脱敏；鉴权只给联网命令 |
| 6 | tag 创建与推送 | 已完成 | `607d54a d824e51 a070991` | tag 自带身份；推送失败保留原因并降级 |
| 7 | 工作流验收 | 已完成 | `a772524` | clone→版本→tag；同日第二次为 -02 |

## M3 构建内核 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | 确认测试基座已隔离 | 已完成 | `` | M1 已落地清库，本任务仅验证 DatabaseResetIT 与全量回归 |
| 2 | V2 迁移（运行类四张表） | 已完成 | `f9dfa63` | build/build_stage/deploy_record/webhook_delivery；H2 约束名走 table_constraints |
| 3 | 运行类实体与仓库 | 已完成 | `a6446e0` | 四实体四仓库四枚举，BuildRepositoryIT 7 用例 |
| 4 | CicdProperties 八字段与 EffectiveSettings | 已完成 | `76c3582` | 测试 ddl-auto 开 validate；H2 迁移 CLOB→TEXT 对齐实体与 MySQL |
| 5 | 日志层与脱敏 | 已完成 | `d19be85` | FileBuildLog/SecretMasker/BuildLogReader，写前脱敏，185 用例全绿 |
| 6 | BuildService（建单/流转/取消/分页/恢复） | 已完成 | `03a42dd` | 项目行锁、buildNo 自增、7 阶段、recover 中断/重入队 |
| 7 | 阶段契约与 PipelineRunner | 已完成 | `03a42dd` | 与 Task 6 编译耦合合并提交；未注册阶段默认失败、WARNING 不中断 |
| 8 | BuildDispatcher（并发/互斥/恢复） | 已完成 | `e06ede9 ca43dff bcf9471` | Semaphore 全局并发 + 项目互斥 + 启动恢复；补独立库隔离 daemon 串扰；drain() 存理论竞态待后续；2026-12-03 修复 drain 丢失唤醒（rerun 信号+退出复查）与关闭分发仍执行 recover |
| 9 | CloneStage 与 MavenBuildStage | 已完成 | `d4bb5b0 bcf9471` | CLONE/BUILD 落地；ProcessCommandRunner 增量加 runKey 取消；GitServiceTest 匿名类适配；2026-12-03 修复 resolveRef 传默认化分支的问题（未指定分支时还原为 null，回落 main→master） |
| 10 | TagStage 与 HTTP 层 | 已完成 | `e773b45` | TAG/重推/HTTP+SSE；计划缺失的三个 HTTP 测试类按契约 §4 自编 |

## M4 镜像阶段 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | stdin 支持与 docker stub 夹具 | 已完成 | `60db054` | CommandSpec 增量加 stdin 组件（保留 maskText/describe/toString）；ProcessCommandRunner 显式接管并总是关闭 stdin；DockerStub 双脚本夹具 |
| 2 | DockerService（探活/build/login/push） | 已完成 | `3e39787` | 探活查 Server 版本、build/login/push 全走 argv；密码仅 stdin；失败带退出码与末 50 行 |
| 3 | Dockerfile 物化（REPO/OVERRIDE） | 已完成 | `92fe408` | REPO 缺失给出 OVERRIDE 提示；OVERRIDE 统一 LF 写入；路径越界走 PathGuard INVALID_PATH |
| 4 | ImageStage（IMAGE 阶段） | 已完成 | `8bb0192` | 落 pipeline.stage（契约 §2）；探活在最前、build 成功才写 imageRef；StageContexts 按实际 8 参构造 |
| 5 | PushStage（PUSH 阶段） | 已完成 | `0fa261a` | 未配置 registry 零调用 SKIPPED；login 失败不 push；push 失败抛异常阻塞部署且保留 imageRef |
| 6 | 链路验收（IMAGE→PUSH） | 已完成 | `c18a20b` | 链路顺序 version→build→login→push；全量 270 用例全绿；密码未入 argv/日志；Linux 真实 docker 手工验证未做（本机无 daemon） |

## M5 部署阶段 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | 占位符抽取 + compose 解析 | 已完成 | `3dfe566` | 抽取 PlaceholderTemplate，CustomTemplateRenderer 保留原 null 报错后委托；REPO 三候选顺序 + OVERRIDE 只替换 {{}} |
| 2 | compose 命令出口（config/up/ps） | 已完成 | `734278c` | config -q / up -d --remove-orphans / ps --format json；非 ASCII slug 归一化；夹具改名 ComposeDockerStub 避免与 M4 冲突 |
| 3 | DEPLOY 锚点配置落盘 | 已完成 | `108e062` | 文件写真实值、快照写掩码后渲染结果；路径越界走 INVALID_PATH；scrub 兜底敏感值 |
| 4 | .env 生成与合并 | 已完成 | `55fbf54` | 强制 SPRING_PROFILES_ACTIVE；保留未覆盖键与注释；同键原位替换去重；CRLF 归一；修正计划 merge 的尾行伪空行 |
| 5 | 部署目录一次写全 + PrepareStage | 已完成 | `b21aa5f` | 实体从 build 移到 deploy（原占位类无人用，双实体映射会炸）；消息列 4000、快照 TEXT 对齐 V2；PrepareStage 在 pipeline.stage |
| 6 | DeployStage（启动与状态快照） | 已完成 | `4071a73` | 未启用零调用 SKIPPED；up 失败记 FAILED 后抛异常；非 running/ps 失败/空列表均 WARNING；不回滚；构造器加 @Autowired |
| 7 | 部署记录接口与历史镜像重部署 | 已完成 | `9db2683` | 重部署只重写部署目录+config -q+up，不产新 build/tag；未知/他人 build 404、无镜像 409；列表不返回快照正文 |

## M6 Webhook 与运维 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | webhook token 派生与 HMAC 验签 | 已完成 | `9a652e3` | token 由主密钥派生不落库（按 slug 隔离）；HMAC 对原始字节验签；比较前各自 SHA-256 防长度泄漏 |
| 2 | push 解析、投递去重与触发决策 | 已完成 | `31980a7` | 决策顺序 404→401→签名→非push→分支→去重→同commit已成功→已在跑；建单失败回滚去重记账；ignored 工厂改名 skipped 避免与访问器冲突 |
| 3 | webhook 控制器与项目地址接口 | 已完成 | `941f91a` | byte[] 原始字节入口；空 body 补判空回 400；webhook 专属 advice 提最高优先级避免被全局 Exception 处理器抢走；GET 地址接口给 UI |
| 4 | 重推 tag | 已完成 | `dc618e6 bcf9471` | 从永久镜像重推，显式 URL 避免 mirror 语义；失败降级 200 FAILED；替换 M3 旧 409 实现，TAG WARNING 成功即翻 SUCCESS；契约 §6 登记 BUILD_NOT_TAGGED 废弃 |
| 5 | 日志与工作区保留清理 | 已完成 | `e4cc4b4` | 日志按 mtime 过期、活跃构建日志豁免；工作区按 buildNo 数值保留；非数字目录跳过；三道闸门拒绝 deploy |
| 6 | 全局设置接口与 V3 迁移 | 已完成 | `f50ebac` | V3 settings 单行表（双份 DDL + 守卫加表）；stored>defaults>常量三级合成；PUT 全量替换；非法 URL/时区 400 |
| 7 | 验收、nginx 运维文档 | 已完成 | `c005718` | nginx 免认证/关闭访问日志/限流文档 + 18 条验收清单 + 已知限制；全量 388 用例全绿 |

## M7 前端与交付 任务明细

| # | 任务 | 状态 | 提交 | 备注 |
|---|---|---|---|---|
| 1 | web 脚手架与路由外壳 | 已完成 | `11f3af2` | Vite/React/TS strict/Tailwind；纸感令牌与字体；60px 顶栏+212px 侧栏+编号导航；404/占位页；3 用例 |
| 2 | 共享契约类型与 API 客户端 | 已完成 | `41dddcb` | 契约前端投影 + fetch 封装（ApiError/NetworkError/204/非 JSON 兜底/Abort 透传）+ 资源端点；7 用例 |
| 3 | UI 原语、项目列表、全局设置 | 已完成 | `e7e3c33` | 纸感 UI 原语与三重编码状态徽章；指标带+项目卡+最近构建表；凭证/仓库设置页；13 用例 |
| 4 | 项目布局与设置页 | 已完成 | `412f8ad` | 约定 placeholder 与三态开关；空串→null 才进请求体；项目 Tab 布局与嵌套路由；16 用例 |
| 5 | 变量页与配置输出页 | 已完成 | `4e5d498` | 变量表/敏感值显示与粘贴导入；配置输出 CRUD 与锚点分组；纯函数 8 用例 |
| 6 | 解析预览抽屉 | 已完成 | `eedbfdf` | 契约字段内的解析结果 + 深度脱敏代码面板；BUILD 锚点说明不伪造；4 用例 |
| 7 | 构建详情（时间线 + SSE 日志） | 已完成 | `331d9a3` | offset 单调保护与指数退避；终态关流；7 阶段时间线 + 终端日志 + SSE 状态条；构建/部署/详情页；15 用例 |
| 8 | 生产构建接入、nginx、交付验证 | 已完成 | `48747c1` | -Pfrontend 单 jar（enforcer 检查真实落点，绕开 3.4.1 的 .. 误判）；SPA 回退；nginx/systemd/env 样例；jar 冒烟 200；后端 388 + 前端 45 用例 |

## 如何验证

Windows：

```powershell
cd backend; .\mvnw.cmd test          # H2 内存库
powershell -ExecutionPolicy Bypass -File demo\m1-demo.ps1   # 端到端 demo
```

Linux / macOS：

```bash
cd backend && ./mvnw -B test          # H2 内存库
./demo/m1-demo.sh                     # 端到端 demo
```

生产路径（MySQL）见 `docs/demo/m1-walkthrough.md`。
