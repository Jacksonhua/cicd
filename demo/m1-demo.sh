#!/usr/bin/env bash
# M1 端到端 demo（Linux / macOS）
# 对应 Windows 版 demo/m1-demo.ps1，两者行为一致，按环境分别维护。
#
# 依赖：bash、curl、git、JDK 17
# 用法：./demo/m1-demo.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKEND="$ROOT/backend"
PORT="${CICD_DEMO_PORT:-18080}"
BASE="http://127.0.0.1:${PORT}"
SECRET_PLAIN="real-secret"
TEST_KEY="Y2ljZC10ZXN0LWtleS0wMTIzNDU2Nzg5YWJjZGVmZ2g="

TMP="$(mktemp -d)"
LOG="$TMP/backend.log"
PID=""

cleanup() {
    set +e
    if [[ -n "$PID" ]] && kill -0 "$PID" 2>/dev/null; then
        kill "$PID" 2>/dev/null
        wait "$PID" 2>/dev/null
    fi
    # spring-boot:run 会 fork 应用进程，按端口兜底清理
    if command -v lsof >/dev/null 2>&1; then
        lsof -ti "tcp:${PORT}" 2>/dev/null | xargs -r kill 2>/dev/null
    elif command -v fuser >/dev/null 2>&1; then
        fuser -k "${PORT}/tcp" >/dev/null 2>&1
    fi
    rm -rf "$TMP"
}
trap cleanup EXIT

require() {
    command -v "$1" >/dev/null 2>&1 || { echo "缺少命令: $1" >&2; exit 1; }
}

require curl
require git

if ! java -version 2>&1 | grep -q 'version "17'; then
    echo "需要 JDK 17，当前：$(java -version 2>&1 | head -1)" >&2
    exit 1
fi

[[ -x "$BACKEND/mvnw" ]] || chmod +x "$BACKEND/mvnw"
export CICD_SECRET_KEY="${CICD_SECRET_KEY:-$TEST_KEY}"

post_json() { # <path> <body-file> -> 打印 HTTP 码，响应体写入 $TMP/resp.json
    curl -sS -o "$TMP/resp.json" -w '%{http_code}' \
        -X POST "${BASE}$1" \
        -H 'Content-Type: application/json' \
        --data-binary "@$2"
}

project_id() {
    grep -o '"id":[0-9]*' "$TMP/resp.json" | head -1 | cut -d: -f2
}

wait_ready() {
    local i
    for i in $(seq 1 60); do
        if curl -sf "${BASE}/api/projects" >/dev/null 2>&1; then
            return 0
        fi
        if [[ -n "$PID" ]] && ! kill -0 "$PID" 2>/dev/null; then
            return 1
        fi
        sleep 1
    done
    return 1
}

echo "=== M1 demo 开始 ==="
echo "后端目录    = $BACKEND"
echo "临时目录    = $TMP"
echo

echo "--- 1. 启动后端（端口 ${PORT}，H2 内存库）---"
(
    cd "$BACKEND"
    exec ./mvnw -q spring-boot:run "-Dspring-boot.run.arguments=--server.port=${PORT}"
) >"$LOG" 2>&1 &
PID=$!

if ! wait_ready; then
    echo "后端启动失败，日志尾部：" >&2
    tail -n 40 "$LOG" >&2 || true
    exit 1
fi
echo "后端已就绪：${BASE}"
echo

echo "--- 2. 创建项目（中文名，验证 slug；imageName 显式指定）---"
cat >"$TMP/project.json" <<'JSON'
{"name":"商店 API","repoUrl":"https://example.com/shop-api.git","imageName":"shop-api"}
JSON
CODE="$(post_json /api/projects "$TMP/project.json")"
PROJECT_ID="$(project_id)"
SLUG="$(grep -o '"slug":"[^"]*"' "$TMP/resp.json" | head -1 | cut -d: -f2 | tr -d '"')"
echo "HTTP ${CODE}  id=${PROJECT_ID}  slug=${SLUG}  imageName=shop-api"
if [[ "$SLUG" != "商店-api" ]]; then
    echo "中文 slug 不符合预期：${SLUG}" >&2
    exit 1
fi
echo "CHECK 通过：中文项目名生成 slug=商店-api"
echo

echo "--- 3. 写 3 个变量（第 3 个为敏感值）---"
cat >"$TMP/v1.json" <<JSON
{"key":"spring.datasource.url","value":"jdbc:mysql://db.example.com:3306/shop?useUnicode=true","isSecret":false,"remark":"数据库地址"}
JSON
cat >"$TMP/v2.json" <<JSON
{"key":"spring.datasource.username","value":"shop_user","isSecret":false}
JSON
cat >"$TMP/v3.json" <<JSON
{"key":"spring.datasource.password","value":"${SECRET_PLAIN}","isSecret":true,"remark":"敏感值，响应中不应下发"}
JSON
for f in v1 v2 v3; do
    CODE="$(post_json "/api/projects/${PROJECT_ID}/variables" "$TMP/${f}.json")"
    echo "HTTP ${CODE}  $(grep -o '"key":"[^"]*"' "$TMP/resp.json")  $(grep -o '"hasValue":[a-z]*' "$TMP/resp.json" || true)"
done
echo

echo "--- 4. 写 2 个配置输出 ---"
cat >"$TMP/o1.json" <<'JSON'
{"name":"app-env","format":"ENV","anchor":"DEPLOY","targetPath":".env","enabled":true,"sort":0}
JSON
cat >"$TMP/o2.json" <<'JSON'
{"name":"app-yml","format":"YML","anchor":"DEPLOY","targetPath":"config/application-prod.yml","enabled":true,"sort":1}
JSON
for f in o1 o2; do
    CODE="$(post_json "/api/projects/${PROJECT_ID}/config-outputs" "$TMP/${f}.json")"
    echo "HTTP ${CODE}  $(grep -o '"name":"[^"]*"' "$TMP/resp.json")  $(grep -o '"targetPath":"[^"]*"' "$TMP/resp.json")"
done
echo

echo "--- 5. 解析预览 /api/projects/${PROJECT_ID}/preview ---"
curl -sS "${BASE}/api/projects/${PROJECT_ID}/preview" -o "$TMP/preview.json"
if command -v python3 >/dev/null 2>&1; then
    python3 -m json.tool "$TMP/preview.json"
else
    cat "$TMP/preview.json"
fi
echo

echo "--- 6. 断言 ---"
if grep -q "$SECRET_PLAIN" "$TMP/preview.json"; then
    echo "预览响应中出现了敏感明文 ${SECRET_PLAIN}" >&2
    exit 1
fi
echo "CHECK 通过：预览响应整体不含敏感明文 ${SECRET_PLAIN}"

if ! grep -q 'SPRING_DATASOURCE_PASSWORD=\\"\*\*\*\*\*\*\*\*\\"' "$TMP/preview.json"; then
    echo ".env 中未找到脱敏后的 SPRING_DATASOURCE_PASSWORD" >&2
    exit 1
fi
echo 'CHECK 通过：.env 中为 SPRING_DATASOURCE_PASSWORD="********"'

if ! grep -q "password: '\*\*\*\*\*\*\*\*'" "$TMP/preview.json"; then
    echo "application-prod.yml 中未找到脱敏后的 password" >&2
    exit 1
fi
echo "CHECK 通过：application-prod.yml 中为 password: '********'"
echo

echo "=== M1 demo 通过 ==="
