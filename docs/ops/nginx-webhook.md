# Webhook 免认证：nginx 配置与运维要求

`POST /api/webhooks/{slug}/{token}` 是平台唯一无统一认证的入口。token 与 GitHub HMAC 签名是唯一防线，nginx 侧必须显式放行且不记录凭证。

## 1. 必须显式跳过统一认证

```nginx
# 统一认证若用 auth_basic：server 级会被子 location 继承，所以这里必须显式关掉。
# 统一认证若用 auth_request：nginx 没有 "off" 写法，必须保证它只写在 location / 里；
#   本 location 用 ^~ 前缀匹配，请求永远不会落到 location /，因此不会触发认证。
location ^~ /api/webhooks/ {
    auth_basic off;
    access_log off;                       # URL 路径里带 token，不能进访问日志
    client_max_body_size 2m;              # push payload 很小，收紧
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Real-IP $remote_addr;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
}
```

三条硬要求：

1. **`location ^~` 前缀匹配**：不被其它正则 location 抢走。
2. **`auth_basic off;`**（若统一认证写在 `server` 级）；`auth_request` 没有 off 写法，只能保证它不出现在 `server` 级。
3. **`access_log off;`**：token 在 URL 路径里，默认访问日志会把凭证写进磁盘。上游应用日志也不打印路径与请求头。

## 2. 建议限流

token 为 32 字符 base64url（约 192 bit），不可猜；限流只是防刷：

```nginx
limit_req_zone $binary_remote_addr zone=webhook:10m rate=30r/m;

location ^~ /api/webhooks/ {
    limit_req zone=webhook burst=10 nodelay;
    # ... 同上
}
```

## 3. GitHub 侧配置

- Payload URL：`GET /api/projects/{id}/webhook` 返回的 `url`（`serverBaseUrl` 未配置时是相对路径，需要自拼主机名）。
- Content type：`application/json`。
- Secret：填同接口返回的 `token`（与 URL 最后一段相同）。
- 事件：只勾 `push`（`ping` 会被忽略并返回 200）。

## 4. 保留策略开关

```yaml
cicd:
  retention-enabled: ${CICD_RETENTION_ENABLED:true}   # false 关闭每日清理
  retention-cron: "${CICD_RETENTION_CRON:0 30 3 * * *}"  # 服务器本地时区
```

清理只删除 `logs/` 里的过期日志与 `workspaces/` 里超出保留数的构建目录；`deploy/` 与 `repos/` 永不自动删除。

## 5. 验证清单

| # | 场景 | 期望 |
|---|---|---|
| 1 | 正确 token + 正确签名 push 默认分支 | 200 `{"accepted":true,...}`，出现 `triggerType=WEBHOOK` 构建 |
| 2 | 错误 token | 401 `WEBHOOK_UNAUTHORIZED`，无构建 |
| 3 | 正确 token + 错误签名 | 401，无构建（不降级走 token 通道） |
| 4 | 只有 token、无签名头 | 200 accepted |
| 5 | `X-GitHub-Event: ping` | 200 `{"ignored":true}` |
| 6 | push 到非默认分支 | 200 ignored |
| 7 | 同一 `X-GitHub-Delivery` 连发两次 | 第一次 accepted，第二次 ignored |
| 8 | 同一 commit 重投（不同 delivery） | 200 ignored（已有 SUCCESS） |
| 9 | 同项目已有 RUNNING 时再来 push | 200 ignored，无残留记账 |
| 10 | 有 tag 的构建点重推 | 200 `{"status":"PUSHED"}`，远端 tag 出现，TAG 阶段 WARNING→SUCCESS |
| 11 | 重推被远端拒绝 | 200 `{"status":"FAILED","message":"..."}`，不 500 |
| 12 | 日志 mtime 改到 40 天前 | 清理后删除，`deploy/` 原封不动 |
| 13 | 7 个工作区、保留 3 | 只剩 5/6/7 |
| 14 | `deploy/{slug}` 里 400 天前的配置 | 仍在 |
| 15 | 新库 `GET /api/settings` | `stored` 为空，`effective` 等于环境变量/默认值 |
| 16 | `PUT` 后 `GET` | `stored` 与 `effective` 都变 |
| 17 | `PUT {}` | 覆盖清空，`effective` 回默认 |
| 18 | nginx 后的 webhook | 不触发统一认证，直接 200 |

## 6. 已知限制

- `maxConcurrentBuilds` 与 `tagTimezone` 的在线修改需重启后生效（调度与打 tag 尚未读 `SettingsService.effective()`）。
- 重推依赖 `repos/{slug}.git` 仍保留该提交；远端 force-push 且镜像被 prune 后重推会返回 `FAILED` 与原因。
- token 由 `CICD_SECRET_KEY` 派生，轮换只能更换主密钥（会连带使已存凭证失效）。
