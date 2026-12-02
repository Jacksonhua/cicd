# cicd

自托管 Java/Maven CI/CD 平台。设计见 `docs/superpowers/specs/2026-12-01-cicd-platform-design.md`，
契约见 `AGENTS.md`。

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
