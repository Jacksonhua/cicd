# Linux 开发与测试清单

面向在 Linux 上开发/测试本项目的人。Windows 侧命令见 `README.md` 与 `AGENTS.md`，两套脚本分别维护。

**生产部署不在本文范围**：单 jar + MySQL + systemd 的完整步骤见 `docs/DEPLOY-LINUX.md`。

## 1. 环境要求

```bash
# Debian / Ubuntu
sudo apt update
sudo apt install -y git curl unzip openjdk-17-jdk

# 确认是 17（系统默认可能是 11/21）
java -version
```

- 不需要单独装 Maven，仓库自带 wrapper
- 测试用 H2 内存库，**不需要 Docker、不需要 MySQL**
- 多 JDK 时用 `update-alternatives --config java` 切到 17

## 2. 拉代码

```bash
git clone <repo> && cd cicd
git config core.autocrlf input     # 保持 LF
chmod +x backend/mvnw demo/m1-demo.sh
```

- 用 `git clone`，不要用 zip/scp 拷贝（会丢执行位和换行）
- 不要从 Windows 拷贝 `data/` 或 `backend/target/`

## 3. 语言环境

```bash
export LANG=C.UTF-8
export LC_ALL=C.UTF-8
```

缺失时先 `sudo locale-gen en_US.UTF-8`。否则中文项目名、git 报错、文件名可能出现乱码。

> `pom.xml` 已声明 `project.build.sourceEncoding=UTF-8`，所以即使 `LANG=C` 也能编译；但运行期日志和文件名仍建议 UTF-8 locale。

## 4. 跑测试

```bash
cd backend
./mvnw -B test        # 全量用例（当前 424 个），0 失败
```

单个类：`./mvnw -B test -Dtest=GitServiceTest`

不依赖网络（依赖已下载后）、Docker、MySQL。git 测试使用临时裸仓库。

## 5. 启动（默认 H2）

```bash
cd backend
export CICD_SECRET_KEY="$(openssl rand -base64 32)"   # 必须正好 32 字节
./mvnw spring-boot:run
```

- 默认 `http://localhost:8080`
- 数据在内存，重启即清空
- 换密钥后旧密文解不开（内存库无所谓）

## 6. 端到端 demo

```bash
./demo/m1-demo.sh
```

行为与 Windows 的 `demo/m1-demo.ps1` 一致：建项目（中文名）→ 3 个变量（含敏感）→ 2 个配置输出 → 解析预览 → 断言无明文。

## 7. MySQL 生产路径

```bash
sudo mysql -e "
CREATE DATABASE IF NOT EXISTS cicd CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'cicd'@'localhost' IDENTIFIED BY '<密码>';
GRANT ALL PRIVILEGES ON cicd.* TO 'cicd'@'localhost';
FLUSH PRIVILEGES;"
```

```bash
export SPRING_PROFILES_ACTIVE=prod
export SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:3306/cicd?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false'
export SPRING_DATASOURCE_USERNAME=cicd
export SPRING_DATASOURCE_PASSWORD='<密码>'
cd backend && ./mvnw spring-boot:run
```

首次启动由 Flyway 建表，随后 `ddl-auto=validate` 校验实体与 DDL。

## 8. 时区

tag 里的日期按 `CICD_TAG_TIMEZONE`（默认 `Asia/Shanghai`）计算，与服务器时区无关；但日志时间、保留策略 cron（03:30）用的是服务器本地时区。不一致时跨零点容易看错"当天序号"：

```bash
timedatectl set-timezone Asia/Shanghai
```

## 9. 权限

SSH 临时凭据由应用主动收紧：`{CICD_HOME}/tmp/ssh` 目录 700，`{uuid}.key` 文件**创建即 600**，命令结束（含失败）立即删除；崩溃遗留的 key 会在下次使用 SSH 凭据时按 2 小时 mtime 清理。Windows 无 POSIX 权限语义，跳过这些设置。

其余文件仍受进程 `umask` 影响：生成的 `.env` 在 `umask 022` 下是 644（同机其他用户可读），而它含敏感变量的真实值。应用目前不主动 chmod，部署时请收紧：

```bash
umask 027
```

systemd 场景在 unit 里加 `UMask=0027`，或按 `docs/DEPLOY-LINUX.md` 把 `CICD_HOME` 设为 `750`、只给服务账号访问。

## 10. 已知 Linux 缺口

| 缺口 | 现状 | 影响 |
|---|---|---|
| 生成文件的权限未主动设置 | `.env` 等受进程 `umask` 影响（SSH 临时私钥已是 700/600） | 同机其他用户可能读到敏感变量，用 `umask 027` 规避 |

自定义构建命令的 `sh -c` 路径、tag 时区配置、SSH 临时私钥权限都已随 M3–M7 完成，不再是缺口。

私有仓库支持 **HTTPS + token** 与 **SSH key**。SSH 凭据的用法：

1. 在「设置 → 凭据」新建 `SSH_KEY`，`secret` 填私钥全文（PEM 或 OpenSSH 新格式），且不要带口令
2. 仓库地址用 `git@host:org/repo.git` 或 `ssh://git@host/org/repo.git`，用户名来自 URL
3. 私钥由应用解密后写到 `{CICD_HOME}/tmp/ssh/{uuid}.key`，目录 700、文件创建即 600，命令结束（含失败）立即删除
4. host key 采用 TOFU：首次连接自动记录到 `{CICD_HOME}/ssh/known_hosts`，之后按记录校验。运行应用的部署用户需要对这两个目录有写权限
5. 需要 **OpenSSH 7.6+**（`StrictHostKeyChecking=accept-new`）；更老的版本请先手工把 host key 写入 `known_hosts`
6. 带口令的私钥会被直接拒绝（避免卡在 stdin）；请提供无口令 key。`SSH_AUTH_SOCK` 会透传给 git 子进程，主机已用 ssh-agent 管理身份时错误提示也会建议使用 agent

HTTPS 仍走 `http.extraHeader`，凭据对同机进程可见；条件允许时优先用 SSH key。

## 11. 工具链脚本

| 用途 | Windows | Linux / macOS |
|---|---|---|
| 端到端 demo | `demo/m1-demo.ps1` | `demo/m1-demo.sh` |
| 更新进度看板 | `scripts/build-progress.ps1` | `scripts/build-progress.py` |

两者输出一致；`docs/PROGRESS.md` 与 `docs/progress.html` 是生成物，不要手改，改 `docs/progress.json`。

## 12. 最小验证顺序

```bash
java -version                  # 17
cd backend && ./mvnw -B test   # 全量用例全绿（当前 424）
CICD_SECRET_KEY=$(openssl rand -base64 32) ./mvnw spring-boot:run
curl -s localhost:8080/api/projects   # []
```

前两步过了，说明 Linux 分支（`sh -c`、`/dev/null`、超时杀进程、空行处理）确实可用，而不只是"看起来跨平台"。
