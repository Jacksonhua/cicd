# cicd

自托管 Java/Maven CI/CD 平台。设计见 `docs/superpowers/specs/2026-12-01-cicd-platform-design.md`，
契约见 `AGENTS.md`。

## 当前进度

**M1–M7 全部完成（58/58）**：后端 424 个用例、前端 45 个用例。

- 进展看板：GitHub 上看 `docs/PROGRESS.md`；本地打开 `docs/progress.html`（截图 `docs/progress.png`）
- 单一数据源：`docs/progress.json`，改完重新生成：
  - Windows：`powershell -ExecutionPolicy Bypass -File scripts\build-progress.ps1`
  - Linux/macOS：`python3 scripts/build-progress.py`
- **生产部署：`docs/DEPLOY-LINUX.md`**（单 jar + MySQL + systemd，先不接 nginx 的版本）
- Linux 开发/测试清单：`docs/LINUX-SETUP.md`
- 端到端走查：`docs/demo/m1-walkthrough.md`

## 环境要求

JDK 17、git。测试使用 H2 内存库，**不需要 Docker、不需要 MySQL**。

## Windows

```powershell
# 测试
cd backend; .\mvnw.cmd test

# 启动（H2，重启即清空）
$env:CICD_SECRET_KEY = "<32 字节 base64>"
cd backend; .\mvnw.cmd spring-boot:run

# 端到端 demo
powershell -ExecutionPolicy Bypass -File demo\m1-demo.ps1
```

## Linux / macOS

```bash
# 测试
cd backend && ./mvnw -B test

# 启动（H2，重启即清空）
export CICD_SECRET_KEY="$(openssl rand -base64 32)"
cd backend && ./mvnw spring-boot:run

# 端到端 demo
./demo/m1-demo.sh
```

如果 `./mvnw` 提示权限不足：`chmod +x backend/mvnw`（用 zip/scp 拷贝会丢执行位）。

## 生产模式（MySQL）

开发默认 H2；切生产时设 `SPRING_PROFILES_ACTIVE=prod` 并提供 `SPRING_DATASOURCE_*`：

```bash
export SPRING_PROFILES_ACTIVE=prod
export SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:3306/cicd?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false'
export SPRING_DATASOURCE_USERNAME=cicd
export SPRING_DATASOURCE_PASSWORD='<密码>'
export CICD_SECRET_KEY='<32 字节 base64>'
cd backend && ./mvnw spring-boot:run
```

首次启动由 Flyway 建表，随后 `ddl-auto=validate` 校验实体与 DDL 一致。

## 说明

- 脚本按环境分别维护：`demo/m1-demo.ps1` / `demo/m1-demo.sh`，`scripts/build-progress.ps1` / `scripts/build-progress.py`
- 生产运行必须有 Docker（流水线在第 3–7 阶段构建镜像、校验并启动 compose）；应用自身不需要容器化
- 前端产物（`web/dist`、`backend/src/main/resources/static`）不入库，打包时必须先 `npm run build`，再用 `-Pfrontend` 打 jar
