# Linux 开发与测试清单

面向在 Linux 上开发/运行本项目的人。Windows 侧命令见 `README.md` 与 `AGENTS.md`，两套脚本分别维护。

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
./mvnw -B test        # 160 个用例，0 失败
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

M2 的验收夹具硬编码 `Asia/Shanghai`，M3 才接 `CICD_TAG_TIMEZONE`。服务器为 UTC 时：

```bash
timedatectl set-timezone Asia/Shanghai
```

否则跨零点时"当天序号"可能差一天。

## 9. 权限

应用目前不主动设置文件权限，默认 `umask 022` 下 `.env` 是 644（同机其他用户可读）。

```bash
umask 027
```

真正的修复在 M5（`.env` 写 600）；SSH 临时私钥由应用自己写成 600 并在用完后删除。

## 10. 已知 Linux 缺口

| 缺口 | 现状 | 何时补 |
|---|---|---|
| 自定义构建命令的 `sh -c` 未实现 | 只有默认 argv 路径 | M3 |
| 文件权限 600 未实现 | `.env` 默认 644（SSH 临时私钥已是 600） | M5 |
| tag 时区硬编码 | 见第 8 条 | M3 |

私有仓库支持 **HTTPS + token** 与 **SSH key**。SSH 凭据的用法：

1. 在「设置 → 凭据」新建 `SSH_KEY`，`secret` 填私钥全文（PEM/OpenSSH 格式），不要带口令
2. 仓库地址用 `git@host:org/repo.git` 或 `ssh://git@host/org/repo.git`，用户名来自 URL
3. 私钥由应用解密后写到 `{CICD_HOME}/tmp/ssh/{uuid}.key`，POSIX 权限 600，命令结束（含失败）立即删除
4. host key 采用 TOFU：首次连接自动记录到 `{CICD_HOME}/ssh/known_hosts`，之后按记录校验。运行应用的部署用户需要对这两个目录有写权限
5. 带口令的私钥会被直接拒绝（无 agent 时可读地报错，不会挂起）；请使用无口令 key 或先在主机上配置 ssh-agent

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
cd backend && ./mvnw -B test   # 160 绿
CICD_SECRET_KEY=$(openssl rand -base64 32) ./mvnw spring-boot:run
curl -s localhost:8080/api/projects   # []
```

前两步过了，说明 Linux 分支（`sh -c`、`/dev/null`、超时杀进程、空行处理）确实可用，而不只是"看起来跨平台"。
