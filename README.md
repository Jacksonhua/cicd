# cicd

自托管 Java/Maven CI/CD 平台。设计见 `docs/superpowers/specs/2026-12-01-cicd-platform-design.md`，
契约见 `AGENTS.md`。

## 当前进度

**M1 配置域已完成（13/13，103 个测试）**，总进度 13/58。

- 进展看板：GitHub 上直接看 `docs/PROGRESS.md`；本地双击 `docs/progress.html` 看可视化看板（截图 `docs/progress.png`）
- 单一数据源：`docs/progress.json`，改完运行 `scripts/build-progress.ps1` 重新生成两个视图
- 端到端走查：`docs/demo/m1-walkthrough.md`

## 本地启动

1. 生成密钥（32 字节 base64），设为 `CICD_SECRET_KEY`
2. `cd backend && ./mvnw spring-boot:run`（Windows 用 `mvnw.cmd`）

开发默认用 H2 内存库，启动即建表、进程退出即清空。切生产时设 `SPRING_PROFILES_ACTIVE=prod` 并提供 `SPRING_DATASOURCE_*`。

## 测试

`cd backend && ./mvnw test`（H2 内存库，不需要 Docker）

## Demo

`powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1`

## 当前进度

M1 配置域已完成（项目/变量/配置输出/凭证/镜像仓库 + 渲染 + 解析预览）。
