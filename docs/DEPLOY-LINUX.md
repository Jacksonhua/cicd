# Linux 生产部署（单 jar + MySQL + systemd）

本文是**先不接 nginx** 的部署方式：后端只监听回环，通过 SSH 隧道或内网防火墙访问。
接统一认证与 webhook 的 nginx 配置见 `ops/nginx/cicd.conf` 与 `docs/ops/nginx-integration.md`。

## 0. 目录与账号约定

| 内容 | 路径 | 说明 |
|---|---|---|
| 程序 | `/opt/cicd/cicd.jar` | 只读，升级时替换 |
| 配置 | `/etc/cicd/cicd.env` | `600 root:root`，含数据库密码与加密密钥 |
| 数据 `CICD_HOME` | `/var/lib/cicd` | `cicd:cicd 750`，必需 |
| 服务账号 | `cicd` | 需要加入 `docker` 组 |
| 端口 | `127.0.0.1:8080` | 平台**没有登录**，不要直接暴露公网 |

`CICD_HOME` 下会生成 `workspaces/`（可删）、`repos/`、`deploy/`（**永久，绝不删**）、`logs/`、`tmp/ssh/`、`ssh/known_hosts`。

## 1. 安装依赖

```bash
sudo apt update
sudo apt install -y openjdk-17-jre-headless git maven mysql-server \
                    docker.io docker-compose-v2 openssl curl
sudo timedatectl set-timezone Asia/Shanghai

java -version    # 17
mvn -v           # 3.9.x，路径一般是 /usr/bin/mvn
docker compose version
```

注意：

- 平台自己会调用 `git`、`mvn`、`docker`，这三个在**运行机**上都要有，不是只有构建机需要
- 不需要单独装 Node，除非你要在这台机器上打包含前端的 jar
- 需要 `docker compose`（v2 子命令），不是旧的 `docker-compose`

## 2. 账号与目录

```bash
sudo useradd --system --home /var/lib/cicd --shell /usr/sbin/nologin cicd
sudo usermod -aG docker cicd

sudo install -d -o root -g root -m 755 /opt/cicd
sudo install -d -o root -g root -m 700 /etc/cicd
sudo install -d -o cicd -g cicd -m 750 /var/lib/cicd
```

加入 `docker` 组等于给了 root 级权限，这台机器只跑平台本身。

## 3. MySQL

```bash
sudo mysql <<'SQL'
CREATE DATABASE IF NOT EXISTS cicd CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'cicd'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME';
GRANT ALL PRIVILEGES ON cicd.* TO 'cicd'@'127.0.0.1';
FLUSH PRIVILEGES;
SQL
```

JDBC 连 `127.0.0.1`，所以账号主机写 `127.0.0.1`（不是 `localhost`，Linux 上后者走 socket）。首次启动由 Flyway 建表。

## 4. 构建 jar

前端产物不入库（`web/dist`、`backend/src/main/resources/static` 都在 `.gitignore` 里），必须自己构建：

```bash
git clone <repo> /tmp/cicd-src
cd /tmp/cicd-src/web
npm ci
npm run build          # 产出 backend/src/main/resources/static 和 web/dist

cd ../backend
./mvnw -B -Pfrontend -DskipTests package
sudo install -o root -g root -m 644 target/cicd-*.jar /opt/cicd/cicd.jar
```

`-Pfrontend` 会在打包时校验前端产物存在；缺了直接失败，不会打出一个只有接口没有页面的 jar。

构建机需要 JDK 17 + Node 20+；也可以在其他机器上构建好，把 jar 拷到 `/opt/cicd/cicd.jar`。

## 5. 配置

```bash
sudo cp ops/cicd.env.example /etc/cicd/cicd.env
sudo sed -i "s|^CICD_SECRET_KEY=$|CICD_SECRET_KEY=$(openssl rand -base64 32)|" /etc/cicd/cicd.env
sudo vi /etc/cicd/cicd.env      # 填 SPRING_DATASOURCE_PASSWORD，确认 CICD_TOOLS_MVN
sudo chown root:root /etc/cicd/cicd.env
sudo chmod 600 /etc/cicd/cicd.env
```

必须确认的三项：

| 变量 | 值 | 不设的后果 |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` | 静默用 H2 内存库，重启数据全丢 |
| `CICD_SECRET_KEY` | `openssl rand -base64 32` | 启动失败；换了旧密文解不开 |
| `CICD_TOOLS_MVN` | `which mvn` 的结果 | systemd 的 PATH 常常找不到 mvn，BUILD 阶段失败 |

`CICD_SECRET_KEY` 定下后就不要再改，也要和数据库备份分开保管。

## 6. systemd

```bash
sudo install -m 644 ops/systemd/cicd.service /etc/systemd/system/cicd.service
sudo systemctl daemon-reload
sudo systemctl enable --now cicd
```

## 7. 首次启动验证

```bash
systemctl status cicd --no-pager
journalctl -u cicd -n 60 --no-pager
curl -s http://127.0.0.1:8080/api/projects     # 期望 []
```

日志里应能看到 `Successfully applied 3 migrations` 和 `Started CicdApplication`。
再确认表已建好：

```bash
mysql -h127.0.0.1 -ucicd -p -e "show tables from cicd;"
```

## 8. 访问方式（无 nginx）

平台没有登录，认证原本由 nginx 前的统一认证负责。没接 nginx 时二选一：

**A. 只监听回环 + SSH 隧道（推荐）**

在 `/etc/cicd/cicd.env` 加一行：

```
SERVER_ADDRESS=127.0.0.1
```

重启后从自己机器：

```bash
ssh -L 8080:127.0.0.1:8080 <user>@<host>
# 浏览器打开 http://127.0.0.1:8080
```

**B. 用防火墙限制来源**

```bash
sudo ufw allow from 10.0.0.0/8 to any port 8080 proto tcp
sudo ufw enable
```

此时 webhook 不可用（需要外网可达 + 免认证路径），等接入 nginx 再用。

## 9. 备份、升级、回滚

```bash
# 备份（deploy 目录不可丢；repos 可重建但慢；workspaces 不用备份）
mysqldump -h127.0.0.1 -ucicd -p cicd > /backup/cicd-$(date +%F).sql
sudo tar czf /backup/cicd-home-$(date +%F).tgz -C /var/lib/cicd deploy repos
sudo cp /etc/cicd/cicd.env /backup/cicd.env.$(date +%F)   # 密钥丢了密文就没用
```

```bash
# 升级
sudo systemctl stop cicd
sudo cp /opt/cicd/cicd.jar /opt/cicd/cicd.jar.bak
sudo install -o root -g root -m 644 target/cicd-*.jar /opt/cicd/cicd.jar
sudo systemctl start cicd
```

Flyway 迁移是单向的：回滚大版本时先恢复数据库备份，再换回旧 jar。

## 10. 排错

| 现象 | 原因 | 处理 |
|---|---|---|
| 启动后数据是空的 | 没设 `SPRING_PROFILES_ACTIVE=prod` | 补上并重启 |
| BUILD 阶段 `命令启动失败: mvn` | systemd PATH 没有 mvn | 设 `CICD_TOOLS_MVN` 绝对路径 |
| 打开页面 404，只有 `/api` 能用 | jar 没打前端 | 先 `npm run build`，再 `-Pfrontend` 打包 |
| IMAGE `命令启动失败: docker` | 没装 Docker | 安装 `docker.io` + `docker-compose-v2` |
| IMAGE `Docker daemon 不可用` | 服务没起或没权限 | `systemctl start docker`，`usermod -aG docker cicd` 后重启服务 |
| TAG 阶段 SKIPPED | 前序 IMAGE/PUSH 失败 | 这是设计：只有产出镜像才打 tag |
| tag 日期差一天 | 时区不一致 | `timedatectl set-timezone Asia/Shanghai` |
| 日志不逐行刷新 | 前面挂了反代且开了缓冲 | 见 nginx 配置里的 `proxy_buffering off` |

## 11. 后续接入 nginx

- 独立部署：直接参考 `ops/nginx/cicd.conf`
- 并入现有反代：按 `docs/ops/nginx-integration.md` 逐段粘

两个关键点：

1. `location ^~ /api/webhooks/` **不挂认证**，否则 webhook 进不来
2. `location ^~ /api/builds/` 要 `proxy_buffering off` + 长 `proxy_read_timeout`，否则 SSE 日志不实时
