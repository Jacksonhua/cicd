# 把平台接进你现有 nginx（操作手册）

适用场景：你已经有一台独立 nginx（可能还托管别的站点），不想替换整份配置，只把 CI/CD 平台挂上去。

**不需要做的：** 不要用 `ops/nginx/cicd.conf` 整份替换现有配置——那是完整 `server` 示例，只作参考。也不要让 nginx 托管前端静态文件：前端已打进单 jar，页面与 SPA 深链接回退由 Spring Boot 提供。

---

## 0. 前提

| 项 | 默认值 | 说明 |
|---|---|---|
| 后端监听 | `127.0.0.1:8080` | 由 `CICD_PORT` 覆盖；建议只监听回环地址 |
| 对外域名 | 你的域名 | 填进下面 `server_name` |
| 统一认证 | 你现有方案 | `auth_request`（SSO）或 `auth_basic` |

后端若还没启动，先确认：

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/api/projects
# 期望 200；返回 000 说明后端没起或端口不对
```

---

## 1. `http { }` 块：加一行限流（可选但建议）

```nginx
limit_req_zone $binary_remote_addr zone=cicd_webhook:10m rate=30r/m;
```

webhook token 是 192 bit 随机串，猜不中；限流只是防刷。

---

## 2. `server { }` 块：加四段

把下面内容放进**为 CI/CD 域名服务的那个** `server` 块。若已有的 `location /`，把认证与代理头补进去即可，不必重复写。

```nginx
client_max_body_size 2m;

# ── 1. webhook：唯一免认证入口 ──────────────────────────
location ^~ /api/webhooks/ {
    auth_basic off;                  # 认证写在 server 级时，必须显式关掉
    access_log off;                  # URL 路径里带 token，绝不能进访问日志
    limit_req zone=cicd_webhook burst=10 nodelay;

    proxy_http_version 1.1;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_pass http://127.0.0.1:8080;   # 不要加结尾斜杠或路径，保持原始路径
}

# ── 2. SSE 实时日志：必须关缓冲 ─────────────────────────
location ^~ /api/builds/ {
    auth_request /_auth;              # ← 换成你现有的认证；用 basic 就换成下面两行
    # auth_basic "CI/CD";
    # auth_basic_user_file /etc/nginx/.htpasswd;

    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_buffering off;              # 不关，日志会攒到最后一次性出现
    proxy_cache off;
    gzip off;
    proxy_read_timeout 3600s;         # 不关，SSE 长连接会被 504
    proxy_send_timeout 3600s;
    proxy_pass http://127.0.0.1:8080;
}

# ── 3. 认证检查端点（用 auth_request 时） ────────────────
location = /_auth {
    internal;
    proxy_pass http://<你的SSO校验地址>;
    proxy_pass_request_body off;
    proxy_set_header Content-Length "";
    proxy_set_header X-Original-URI $request_uri;
}

# ── 4. 其余接口与页面：必须挂认证 ────────────────────────
location / {
    auth_request /_auth;              # ← 换成本文第 3 节的写法
    # auth_basic "CI/CD";
    # auth_basic_user_file /etc/nginx/.htpasswd;

    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_read_timeout 120s;
    proxy_pass http://127.0.0.1:8080;
}
```

### 两个必须注意的坑

1. **`auth_request` 不能被子 location 关闭。** 如果你现在把它写在 `server` 级，必须移到各 `location` 里；否则 webhook 也会被拦。`auth_basic` 可以用 `auth_basic off;` 关闭。
2. **`^~` 不能省。** 否则 `/api/webhooks/...` 可能被你的正则 location（`\.(js|css|png)$` 之类）抢走，认证或 `access_log` 就失效了。

---

## 3. 生效

```bash
sudo nginx -t && sudo systemctl reload nginx
```

---

## 4. 验收（4 条，全部通过才算接好）

```bash
# ① webhook 未被认证拦截：错误 token 应返回 401 JSON，而不是登录页/302
curl -i -X POST https://<域名>/api/webhooks/nope/badtoken \
     -H 'Content-Type: application/json' -H 'X-GitHub-Event: push' -d '{}'
# 期望：HTTP 401，body 含 "WEBHOOK_UNAUTHORIZED"

# ② 其余接口仍受保护：未登录应是 401/302，而不是 200
curl -i https://<域名>/api/projects

# ③ 页面可访问（登录后）
curl -s -o /dev/null -w '%{http_code}\n' https://<域名>/
# 期望 200

# ④ 访问日志里搜不到 token（token 在 URL 路径里）
sudo grep -r 'api/webhooks' /var/log/nginx/ | head
# 期望：无输出
```

SSE 只能在浏览器里确认：打开某个构建详情页，日志应**逐行**出现；如果最后一次性刷出，说明 `proxy_buffering off` 没生效。

---

## 5. 故障排查

| 现象 | 原因 | 处理 |
|---|---|---|
| GitHub 投递显示 401 / 302 | webhook 落到了带认证的 location | 检查 `^~` 前缀与 `auth_request` 是否写在 `server` 级 |
| GitHub 投递 404 | `proxy_pass` 写了路径（如 `/api/`），路径被改写 | `proxy_pass` 只写 `http://127.0.0.1:8080` |
| 刷新 `/projects/1/settings` 404 | 请求没到后端，或被别的 location 处理 | 确认 `location /` 代理到 8080；静态文件不需要 `try_files` |
| 日志一次性刷出 / 504 | SSE location 缺 `proxy_buffering off` 或 `proxy_read_timeout` | 补上并 `reload` |
| 上传/构建请求 413 | `client_max_body_size` 太小 | 平台请求体很小，`2m` 足够；不要改大 webhook 的 |
| 接入后全站都要登录两次 | `auth_request` 同时写在 `server` 与 `location` | 只保留 `location` 里的 |

---

## 6. 回滚

删掉上述四个 location 与 `limit_req_zone`，`nginx -t && systemctl reload nginx` 即可。平台本身不受影响（它只监听回环端口）。

---

## 7. 相关文件

- `ops/nginx/cicd.conf` — 完整 `server` 示例（参考用）
- `docs/ops/nginx-webhook.md` — webhook 免认证与 M6 验收清单
- `ops/systemd/cicd.service`、`ops/cicd.env.example` — 服务托管与环境变量
