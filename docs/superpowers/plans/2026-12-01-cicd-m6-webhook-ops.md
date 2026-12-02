# M6 运维能力 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让平台无人值守可用：GitHub push 自动触发构建（token + HMAC 双通道验签、分支过滤、投递去重、同 commit 短路），TAG 推送失败后可一键重推，日志与工作区按策略清理，并发/保留/服务器地址等全局设置可在线修改。

**Architecture:** `webhook` 包是**不设防区域**，自己做尽调：token 与签名是唯一防线，控制器只负责把原始字节交给 `WebhookService`，所有决策（事件类型、分支、去重、commit 短路、已在跑）集中在 `WebhookService.handle` 一处，便于逐条测试。清理与设置属于 `retention` / `settings` 两个独立包，只读 M3 的表、不碰 M3 的状态机。重推 tag 复用 M2 的 `GitService`，从本地镜像补 tag 对象再推，不依赖已删的工作区。

**Tech Stack:** 承接 M1/M2/M3（Java 17、Spring Boot 3.3.x、MySQL 8、Flyway、JUnit 5、AssertJ、MockMvc、Mockito）；本阶段不新增第三方依赖（HMAC 用 JDK `javax.crypto.Mac`，十六进制用 `java.util.HexFormat`）。

## Global Constraints

承接 M1/M2/M3 全部约束，并新增：

- **webhook 路径免登录**：`/api/webhooks/{slug}/{token}` 是集群里唯一无认证入口，token / GitHub HMAC 签名是**唯一**防线。任何新增校验都必须在这里，不得依赖"内网所以安全"。
- **nginx 必须显式跳过统一认证**：`/api/webhooks/` 是唯一例外，见 Task 3 / Task 7 的配置片段。这是部署注意事项，不是可选项——漏掉就是 401，写多就是全站裸奔。
- **日志里不得出现 token 或签名原文**：不打印请求头、不打印路径、不打印 `X-Hub-Signature-256`。拒绝日志只记 `slug` + 脱敏后的 `deliveryId` + 原因枚举。
- **验签必须对原始字节做**：控制器用 `@RequestBody byte[]` 接收，禁止 `@RequestBody SomeDto`（Jackson 先消费流、再序列化回来，字节已变）。M6 不引入 `ContentCachingRequestWrapper` 之类的过滤链。
- **HMAC 与 token 的比较一律常量时间**：统一走 `MessageDigest.isEqual`，且**先各自 SHA-256 再比较**（JDK 的 `isEqual` 长度不等时提前返回，会泄漏长度）。
- **清理绝不触碰 `deploy/{slug}`**：删除任何路径前用 `PathGuard` 校验它仍在 `CICD_HOME` 下、且在本次清理的基目录（`logs` / `workspaces`）内，并显式拒绝 `deploy` 前缀。
- **`null` = 用约定**：`settings` 表只存"被显式覆盖的值"，未覆盖的列写 `NULL`，运行时由 `SettingsService` 与环境变量/`application.yml` 合成唯一一份 `EffectiveSettings`。`PUT /api/settings` 是**全量替换**，省略字段 = 清空该覆盖。
- **不修改 `AbstractIntegrationTest`**：M6 的 IT 直接继承 M3 改造后的版本（H2 内存库 + 每用例清库）。M6 不新增测试基座、不改基类，也不依赖 Docker。
- **不改共享契约里的既有签名**：`BuildStatus` / `StageStatus` / `StageType` / `BuildResponse` / SSE 事件名 / 错误码一个都不动。新增能力一律落到新类。
- 本阶段不做前端（M7）。

---

## 与 M3/M2 的接口约定（唯一耦合点）

`_shared-contract.md` 冻结了 HTTP 层，主会话已把 M6 需要的服务层签名统一并落到 M3。下表是**已定稿**的接口，M6 严格按此编写；确需变更时先改共享契约，再改 M3，最后改本节，不要在 M6 里另起一套名字。

| 需要的能力 | 约定签名 | M6 中的唯一调用点 |
|---|---|---|
| 创建构建 | `BuildService.create(long projectId, BuildRequest request, TriggerType triggerType, String triggerBy) : Build`（M3 已加此重载） | `WebhookBuildLauncher` |
| 构建请求体 | `BuildRequest(String branch, String commit, Boolean tagPush)`（`tagPush=null` 即用约定） | `WebhookBuildLauncher` |
| 触发器枚举 | `TriggerType { MANUAL, WEBHOOK }`（`build.trigger_type` 的取值） | `WebhookBuildLauncher` |
| `Build` 实体 | `getId() : Long`、`getBuildNo() : int/Integer`、`getProjectId() : Long`、`getCommitSha()`、`getTagName()`、`getImageRef()` | `WebhookBuildLauncher`、`RetagService` |
| `BuildRepository` | `JpaRepository<Build, Long>`（`findById`） | `RetagService` |
| `Build` 表列名 | `id / project_id / build_no / commit_sha / status / tag_name / log_path`（取自设计稿 §4.2） | `SuccessfulBuildLookup`、`ActiveBuildLogs` |
| `webhook_delivery` 归属 | M3 的 V2 创建，列 `id / project_id / delivery_id / received_at`，唯一键 `(project_id, delivery_id)`，`delivery_id` **长度 ≥ 64** | `WebhookDeliveryStore` |

两个只读查询（成功构建短路、活跃日志保护）**故意**用 JdbcTemplate 写在 M6 里，而不是给 `BuildRepository` 加方法——避免为了一个查询去改 M3 的文件，也避免 M3/M6 的仓库接口冲突。若 M3 的 `build.commit_sha` / `log_path` 列名不同，只改这两条 SQL。

> `webhook_delivery.delivery_id` 的长度请在 M3 落地后核对一次：本计划生成的自造 id 最长 48 字符（`h-` + 46 位十六进制），GitHub 的 delivery UUID 为 36 字符。若 M3 用了 `VARCHAR(36)`，在 V3 里补 `ALTER TABLE webhook_delivery MODIFY delivery_id VARCHAR(100) NOT NULL;`（迁移只增不改，改列宽放新文件里）。

`GET /api/projects/{id}/webhook` 已登记进 `_shared-contract.md` §4，路径与响应结构见 Task 3，不再作为偏差项。

---

## 文件结构

```
backend/src/main/java/com/local/cicd/
  webhook/
    WebhookController.java         POST /api/webhooks/{slug}/{token}（原始字节入口）
    WebhookConfigController.java   GET /api/projects/{id}/webhook（把 URL/token 给 UI）
    WebhookService.java            唯一决策点（验签/事件/分支/去重/短路/触发）
    WebhookInvocation.java         slug + token + headers + raw body
    WebhookHeaders.java            event / signature256 / deliveryId / gitlabUuid
    WebhookEvent.java              解析后的 push 事件
    WebhookOutcome.java            ignored 或 triggered(buildId, buildNo)
    WebhookTokens.java             token 派生 + 常量时间比较
    SignatureVerifier.java         GitHub X-Hub-Signature-256 验签
    WebhookDeliveryIds.java        投递 id 选取与兜底
    GitHubPushParser.java          payload → WebhookEvent
    WebhookDeliveryStore.java      webhook_delivery 写入/删除
    SuccessfulBuildLookup.java     同 commit 已有 SUCCESS 查询（JdbcTemplate）
    WebhookBuildLauncher.java      唯一调用 BuildService.create 的地方
    WebhookPayloadException.java
    WebhookExceptionHandler.java   只作用于 WebhookController 的 400
    dto/IgnoredResponse.java
    dto/AcceptedResponse.java
    dto/WebhookConfigResponse.java
  build/
    RetagService.java              POST /api/builds/{id}/retag 的业务实现
    RetagController.java
    dto/RetagResponse.java
  retention/
    RetentionService.java          runOnce()：清日志 + 清工作区
    RetentionScheduler.java        @Scheduled 每天一次
    RetentionConfig.java           @EnableScheduling
    RetentionReport.java
    ActiveBuildLogs.java           活跃构建的日志路径（接口 + JDBC 实现）
  settings/
    SettingsRow.java               settings 表单行实体
    SettingsRepository.java
    SettingsService.java           stored / defaults / effective 三级合成
    SettingsController.java        GET/PUT /api/settings
    EffectiveSettings.java         运行期唯一读取口（全是非空具体值）
    SettingsValues.java            HTTP 层的可空视图（null = 用约定）
    dto/SettingsRequest.java
    dto/SettingsResponse.java
backend/src/main/resources/db/migration/
    mysql/V3__settings.sql         只建 settings 表，不插种子行
    h2/V3__settings.sql            同表同列，H2 方言
backend/src/test/java/com/local/cicd/
    webhook/WebhookTokensTest.java
    webhook/SignatureVerifierTest.java
    webhook/GitHubPushParserTest.java
    webhook/WebhookServiceTest.java
    webhook/WebhookControllerIT.java
    webhook/WebhookDeliveryStoreIT.java
    build/RetagControllerIT.java
    build/GitTagRepushTest.java
    retention/RetentionServiceTest.java
    settings/SettingsControllerIT.java
    common/PathGuardTest.java      （追加 3 个用例）
    common/SecretCipherTest.java   （追加 1 个用例）
```

---

### Task 1: Webhook 凭证与签名原语

**Files:**
- Modify: `backend/src/main/java/com/local/cicd/common/SecretCipher.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookTokens.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/SignatureVerifier.java`
- Test: `backend/src/test/java/com/local/cicd/common/SecretCipherTest.java`（追加）
- Test: `backend/src/test/java/com/local/cicd/webhook/WebhookTokensTest.java`
- Test: `backend/src/test/java/com/local/cicd/webhook/SignatureVerifierTest.java`

**Interfaces:**
- Consumes: `SecretCipher`（M1）、`CicdProperties`（M1）
- Produces:
  - `SecretCipher.derive(String purpose) : byte[]`（HMAC-SHA256 派生，稳定、与主密钥不可互推）
  - `WebhookTokens.tokenFor(String slug) : String`（32 字符 base64url，路径安全）
  - `WebhookTokens.matches(String slug, String candidate) : boolean`
  - `WebhookTokens.constantTimeEquals(String expected, String actual) : boolean`
  - `SignatureVerifier.verifyGitHub(byte[] rawBody, String header, String secret) : boolean`

**决策：token 不落库，由 `CICD_SECRET_KEY` 派生。** 理由：`project` 表没有 webhook token 列，加列要动 M1 的表结构；派生方案零存储、零迁移、多项目互不通用（按 slug 隔离），且 `CICD_SERVER_BASE_URL` 本来就要求平台"生成 webhook URL"给用户。代价：轮换 token 只能换 `CICD_SECRET_KEY`（会连带影响已加密的凭证，属已知限制，见 Task 7 遗留风险）。被否决的方案：`project.webhook_token` 新列（要改 M1 DDL）、全局单 token（一处泄漏即全站可触发）。

**决策：GitHub 的 Webhook Secret 就填这个 token。** 用户在 GitHub 侧配置：Payload URL = 平台展示的 URL，Secret = URL 里那一段 token。这样"URL 里的 token"与"签名密钥"是同一个凭证，只有一份东西要保管；代价是签名不比 token 提供更强保证（两者同级），收益是：URL 若从访问日志泄漏，攻击者仍需该 token 才能过签名——实际上等价，但签名通道让"平台可以只暴露签名校验、后续再把 token 从路径里去掉"成为可能。

- [ ] **Step 1: 追加失败测试（`SecretCipherTest`）**

在 `SecretCipherTest` 末尾追加：

```java
    @Test
    void derivesStableKeyPerPurpose() {
        byte[] first = cipher.derive("webhook-token:demo");
        byte[] again = cipher.derive("webhook-token:demo");

        assertThat(first).hasSize(32).isEqualTo(again);
        assertThat(cipher.derive("webhook-token:other")).isNotEqualTo(first);
    }
```

- [ ] **Step 2: 写失败测试（`WebhookTokensTest`）**

```java
package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.SecretCipher;
import org.junit.jupiter.api.Test;

class WebhookTokensTest {

    private static final String KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";

    private final WebhookTokens tokens =
        new WebhookTokens(new SecretCipher(new CicdProperties("/tmp", KEY)));

    @Test
    void producesPathSafeTokenOfFixedLength() {
        String token = tokens.tokenFor("demo");

        assertThat(token).hasSize(32).matches("[A-Za-z0-9_-]{32}");
    }

    @Test
    void isStablePerSlugAndDiffersAcrossSlugs() {
        assertThat(tokens.tokenFor("demo")).isEqualTo(tokens.tokenFor("demo"));
        assertThat(tokens.tokenFor("demo")).isNotEqualTo(tokens.tokenFor("demo2"));
    }

    @Test
    void matchesOnlyTheExactToken() {
        String token = tokens.tokenFor("demo");

        assertThat(tokens.matches("demo", token)).isTrue();
        assertThat(tokens.matches("demo", token + "x")).isFalse();
        assertThat(tokens.matches("demo", token.substring(1))).isFalse();
        assertThat(tokens.matches("demo", null)).isFalse();
        assertThat(tokens.matches("demo", "")).isFalse();
        assertThat(tokens.matches("other", token)).isFalse();
    }

    @Test
    void comparesWithoutLengthLeak() {
        assertThat(WebhookTokens.constantTimeEquals("abc", "abc")).isTrue();
        assertThat(WebhookTokens.constantTimeEquals("abc", "abcd")).isFalse();
        assertThat(WebhookTokens.constantTimeEquals(null, null)).isTrue();
        assertThat(WebhookTokens.constantTimeEquals("abc", null)).isFalse();
    }
}
```

- [ ] **Step 3: 写失败测试（`SignatureVerifierTest`）**

```java
package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class SignatureVerifierTest {

    private static final String SECRET = "s3cr3t-webhook-token";

    private final SignatureVerifier verifier = new SignatureVerifier();

    /** 独立实现，故意不复用被测代码的 HMAC 路径。 */
    private static String sign(byte[] body, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    @Test
    void acceptsSignatureComputedOverRawBytes() throws Exception {
        byte[] body = "{\"ref\":\"refs/heads/main\",\"note\":\"中文 \"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(body, sign(body, SECRET), SECRET)).isTrue();
    }

    @Test
    void rejectsTamperedBody() throws Exception {
        byte[] body = "{\"after\":\"abc\"}".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "{\"after\":\"abd\"}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(tampered, sign(body, SECRET), SECRET)).isFalse();
    }

    @Test
    void rejectsWrongSecret() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        assertThat(verifier.verifyGitHub(body, sign(body, "other"), SECRET)).isFalse();
    }

    @Test
    void rejectsMissingOrForeignHeader() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String sha1 = sign(body, SECRET).replace("sha256=", "sha1=");

        assertThat(verifier.verifyGitHub(body, null, SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, "", SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, sha1, SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, "sha256=", SECRET)).isFalse();
        assertThat(verifier.verifyGitHub(body, sign(body, SECRET), "")).isFalse();
    }

    @Test
    void toleratesUppercaseHex() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = sign(body, SECRET).toUpperCase(java.util.Locale.ROOT);

        assertThat(verifier.verifyGitHub(body, header, SECRET)).isTrue();
    }

    @Test
    void rejectsTruncatedSignature() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String header = sign(body, SECRET).substring(0, 20);

        assertThat(verifier.verifyGitHub(body, header, SECRET)).isFalse();
    }
}
```

- [ ] **Step 4: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SecretCipherTest,WebhookTokensTest,SignatureVerifierTest`
Expected: 编译失败（`derive` / `WebhookTokens` / `SignatureVerifier` 不存在）

- [ ] **Step 5: 给 `SecretCipher` 加派生方法**

在 `SecretCipher` 内、`decrypt` 之后追加（`key` 字段是 `SecretKeySpec`，可直接用于 `Mac.init`）：

```java
    /** 用主密钥派生用途隔离的子密钥：同一 purpose 恒定，不同 purpose 互不相关，不泄漏主密钥。 */
    public byte[] derive(String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(("cicd:" + purpose).getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new SecretCipherException("派生子密钥失败", e);
        }
    }
```

新增 import：`import javax.crypto.Mac;`。

- [ ] **Step 6: 写 `WebhookTokens`**

```java
package com.local.cicd.webhook;

import com.local.cicd.common.SecretCipher;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import org.springframework.stereotype.Component;

@Component
public class WebhookTokens {

    private static final int TOKEN_LENGTH = 32;

    private final SecretCipher cipher;

    public WebhookTokens(SecretCipher cipher) {
        this.cipher = cipher;
    }

    /**
     * 项目 webhook token：由 CICD_SECRET_KEY 派生，不落库、可随时重算，按 slug 隔离。
     * 输出 32 个 base64url 字符（192 bit 熵），可直接放进 URL 路径段。
     */
    public String tokenFor(String slug) {
        byte[] raw = cipher.derive("webhook-token:" + slug);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
            .substring(0, TOKEN_LENGTH);
    }

    public boolean matches(String slug, String candidate) {
        return constantTimeEquals(tokenFor(slug), candidate);
    }

    /**
     * 先各自 SHA-256 再比较：MessageDigest.isEqual 在长度不同时会立刻返回，
     * 直接比较原串会泄漏 token 长度，摘要后两侧长度恒为 32 字节。
     */
    public static boolean constantTimeEquals(String expected, String actual) {
        return MessageDigest.isEqual(sha256(expected), sha256(actual));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                .digest(value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }
}
```

- [ ] **Step 7: 写 `SignatureVerifier`**

```java
package com.local.cicd.webhook;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class SignatureVerifier {

    private static final String PREFIX = "sha256=";
    private static final String ALGORITHM = "HmacSHA256";

    /**
     * GitHub 的 X-Hub-Signature-256 = "sha256=" + hex(HMAC-SHA256(rawBody, secret))。
     * rawBody 必须是请求体的原始字节：换行、空格、字段顺序都不能被重新序列化。
     */
    public boolean verifyGitHub(byte[] rawBody, String header, String secret) {
        if (rawBody == null || rawBody.length == 0
            || header == null || secret == null || secret.isEmpty()) {
            return false;
        }
        String normalized = header.trim().toLowerCase(Locale.ROOT);
        if (!normalized.startsWith(PREFIX) || normalized.length() != PREFIX.length() + 64) {
            return false;
        }
        String expected = PREFIX + HexFormat.of().formatHex(hmac(rawBody, secret));
        return WebhookTokens.constantTimeEquals(expected, normalized);
    }

    static byte[] hmac(byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), ALGORITHM));
            return mac.doFinal(body);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", e);
        }
    }
}
```

`normalized.length() != PREFIX.length() + 64` 提前挡掉截断/超长签名；真正的比较仍然是常量时间。

- [ ] **Step 8: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SecretCipherTest,WebhookTokensTest,SignatureVerifierTest`
Expected: PASS（`SecretCipherTest` 6 个、`WebhookTokensTest` 4 个、`SignatureVerifierTest` 6 个）

- [ ] **Step 9: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common/SecretCipher.java \
        backend/src/main/java/com/local/cicd/webhook \
        backend/src/test/java/com/local/cicd/common/SecretCipherTest.java \
        backend/src/test/java/com/local/cicd/webhook/WebhookTokensTest.java \
        backend/src/test/java/com/local/cicd/webhook/SignatureVerifierTest.java
git commit -m "feat: webhook token 派生与 GitHub HMAC 验签原语"
```

---

### Task 2: push 事件解析、投递去重与构建触发

**Files:**
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookEvent.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookHeaders.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookInvocation.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookOutcome.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookPayloadException.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookDeliveryIds.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/GitHubPushParser.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookDeliveryStore.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/SuccessfulBuildLookup.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookBuildLauncher.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookService.java`
- Test: `backend/src/test/java/com/local/cicd/webhook/GitHubPushParserTest.java`
- Test: `backend/src/test/java/com/local/cicd/webhook/WebhookServiceTest.java`
- Test: `backend/src/test/java/com/local/cicd/webhook/WebhookDeliveryStoreIT.java`

**Interfaces:**
- Consumes: `ProjectRepository`、`ProjectSettingsResolver`（M1）、`BuildService`/`Build`/`BuildRequest`/`TriggerType`（M3，见"接口约定"）、`WebhookTokens`/`SignatureVerifier`（Task 1）
- Produces:
  - `WebhookHeaders(String event, String signature256, String deliveryId, String gitlabEventUuid)`
  - `WebhookInvocation(String slug, String token, WebhookHeaders headers, byte[] body)`
  - `WebhookEvent(String branch, String commitSha, String commitMessage, String pusher, boolean deleted)`
  - `WebhookOutcome(boolean ignored, Long buildId, Integer buildNo)` + `ignored()` / `triggered(long, int)`
  - `WebhookService.handle(WebhookInvocation) : WebhookOutcome`
  - `WebhookDeliveryStore.tryRecord(long projectId, String deliveryId) : boolean`、`forget(long, String)`
  - `WebhookDeliveryIds.of(WebhookHeaders, byte[] body) : String`（≤ 48 字符）

**决策：拒绝与忽略的判定顺序**（同时是测试矩阵的顺序）：

1. 项目不存在 → **404** `PROJECT_NOT_FOUND`
2. token 不匹配 → **401** `WEBHOOK_UNAUTHORIZED`
3. 带了 `X-Hub-Signature-256` 但验不过 → **401**（有签名就必须验，验不过不允许降级成 token 通道）
4. 不是 `push` 事件（`X-GitHub-Event` 缺失或为 `ping` 等）→ **200** `{"ignored":true}`
5. 分支删除 / 非分支 ref / 分支不是默认分支 → **200** `{"ignored":true}`
6. 投递重复（唯一键冲突）→ **200** `{"ignored":true}`
7. 同一 commit 已有 `SUCCESS` 构建 → **200** `{"ignored":true}`
8. 同项目已有 `RUNNING`（`BuildService` 抛 `BUILD_ALREADY_RUNNING`）→ **200** `{"ignored":true}`
9. 其它 → **200** `{"accepted":true,"buildId":..,"buildNo":..}`

去重记录放在 4/5 之后、6 之前：垃圾请求不污染 `webhook_delivery`，但"忽略也要记账"，避免 GitHub 重投把同一个分支删除事件算成新事件。若第 8 步之后创建构建抛了**其它**异常（磁盘满、探活失败），**回滚去重记录**再抛出，让 GitHub 的重试有意义。

**决策：分支判定。** 项目显式配了 `default_branch` 就只认它；没配（`null` = 用约定）时同时接受 `main` 与 `master`——因为 M2 的 checkout 约定是"main 不存在则 master"，webhook 必须与之一致，否则只有 master 分支的仓库永远不会被触发。

- [ ] **Step 1: 写失败测试（`GitHubPushParserTest`）**

```java
package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class GitHubPushParserTest {

    private final GitHubPushParser parser = new GitHubPushParser(new ObjectMapper());

    private WebhookEvent parse(String json) {
        return parser.parse(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void parsesBranchCommitAndFirstLineOfMessage() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567",
             "deleted":false,
             "head_commit":{"message":"feat: 加订单接口\\n\\n第二段说明"},
             "pusher":{"name":"octocat"}}
            """);

        assertThat(event.branch()).isEqualTo("main");
        assertThat(event.commitSha()).isEqualTo("9f1c2b3d4e5f60718293a4b5c6d7e8f901234567");
        assertThat(event.commitMessage()).isEqualTo("feat: 加订单接口");
        assertThat(event.pusher()).isEqualTo("octocat");
        assertThat(event.deleted()).isFalse();
    }

    @Test
    void marksZeroShaAsDeleted() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"0000000000000000000000000000000000000000",
             "deleted":true}
            """);

        assertThat(event.deleted()).isTrue();
        assertThat(event.commitMessage()).isNull();
    }

    @Test
    void keepsNullBranchForTagRefs() {
        WebhookEvent event = parse("""
            {"ref":"refs/tags/v1.0.0","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567"}
            """);

        assertThat(event.branch()).isNull();
        assertThat(event.deleted()).isFalse();
    }

    @Test
    void fallsBackToSenderLogin() {
        WebhookEvent event = parse("""
            {"ref":"refs/heads/main","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567",
             "sender":{"login":"ci-bot"}}
            """);

        assertThat(event.pusher()).isEqualTo("ci-bot");
    }

    @Test
    void failsOnMalformedPayload() {
        assertThatThrownBy(() -> parse("not json"))
            .isInstanceOf(WebhookPayloadException.class);
        assertThatThrownBy(() -> parse("{\"ref\":\"refs/heads/main\",\"after\":\"zzz\"}"))
            .isInstanceOf(WebhookPayloadException.class)
            .hasMessageContaining("after");
        assertThatThrownBy(() -> parser.parse(new byte[0]))
            .isInstanceOf(WebhookPayloadException.class);
    }
}
```

- [ ] **Step 2: 写失败测试（`WebhookServiceTest`）**

```java
package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.common.ApiException;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.SecretCipher;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.project.ProjectSettingsResolver;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WebhookServiceTest {

    private static final String KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";
    private static final String SHA = "9f1c2b3d4e5f60718293a4b5c6d7e8f901234567";

    private ProjectRepository projects;
    private WebhookDeliveryStore deliveries;
    private SuccessfulBuildLookup successfulBuilds;
    private BuildService buildService;
    private WebhookTokens tokens;
    private WebhookService service;
    private Project project;

    @BeforeEach
    void setUp() {
        projects = mock(ProjectRepository.class);
        deliveries = mock(WebhookDeliveryStore.class);
        successfulBuilds = mock(SuccessfulBuildLookup.class);
        buildService = mock(BuildService.class);

        tokens = new WebhookTokens(new SecretCipher(new CicdProperties("/tmp", KEY)));
        service = new WebhookService(projects, new ProjectSettingsResolver(), tokens,
            new SignatureVerifier(), new GitHubPushParser(new ObjectMapper()),
            deliveries, successfulBuilds, new WebhookBuildLauncher(buildService));

        project = new Project();
        project.setId(1L);
        project.setName("Hook Demo");
        project.setSlug("hook-demo");
        project.setRepoUrl("https://example.com/hook.git");

        when(projects.findBySlug("hook-demo")).thenReturn(Optional.of(project));
        when(deliveries.tryRecord(anyLong(), anyString())).thenReturn(true);
        when(successfulBuilds.existsFor(anyLong(), anyString())).thenReturn(false);
    }

    private WebhookInvocation call(String event, String token, String body, String deliveryId) {
        return new WebhookInvocation("hook-demo", token,
            new WebhookHeaders(event, null, deliveryId, null),
            body.getBytes(StandardCharsets.UTF_8));
    }

    private String push(String branch, String sha) {
        return """
            {"ref":"refs/heads/%s","after":"%s","deleted":false,
             "head_commit":{"message":"feat: x"},"pusher":{"name":"octocat"}}
            """.formatted(branch, sha);
    }

    private Build stubCreatedBuild() {
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(77L);
        when(build.getBuildNo()).thenReturn(3);
        when(buildService.create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString()))
            .thenReturn(build);
        return build;
    }

    @Test
    void rejectsWrongTokenWithUnauthorized() {
        assertThatThrownBy(() -> service.handle(
            call("push", "wrong", push("main", SHA), "d-1")))
            .isInstanceOf(ApiException.class)
            .satisfies(e -> {
                ApiException api = (ApiException) e;
                assertThat(api.code()).isEqualTo("WEBHOOK_UNAUTHORIZED");
                assertThat(api.status().value()).isEqualTo(401);
            });

        verify(deliveries, never()).tryRecord(anyLong(), anyString());
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void rejectsBadSignatureWhenHeaderPresent() {
        String token = tokens.tokenFor("hook-demo");
        WebhookInvocation badSignature = new WebhookInvocation("hook-demo", token,
            new WebhookHeaders("push", "sha256=" + "0".repeat(64), "d-2", null),
            push("main", SHA).getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.handle(badSignature))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("webhook");
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsGoodSignatureOverRawBody() throws Exception {
        String token = tokens.tokenFor("hook-demo");
        byte[] body = push("main", SHA).getBytes(StandardCharsets.UTF_8);
        String signature = "sha256=" + java.util.HexFormat.of().formatHex(
            SignatureVerifier.hmac(body, token));
        stubCreatedBuild();

        WebhookOutcome outcome = service.handle(new WebhookInvocation("hook-demo", token,
            new WebhookHeaders("push", signature, "d-3", null), body));

        assertThat(outcome.ignored()).isFalse();
        assertThat(outcome.buildId()).isEqualTo(77L);
        assertThat(outcome.buildNo()).isEqualTo(3);
    }

    @Test
    void ignoresNonPushEvent() {
        String token = tokens.tokenFor("hook-demo");

        WebhookOutcome outcome = service.handle(
            call("ping", token, "{\"zen\":\"hi\"}", "d-4"));

        assertThat(outcome.ignored()).isTrue();
        verify(deliveries, never()).tryRecord(anyLong(), anyString());
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBranchMismatch() {
        String token = tokens.tokenFor("hook-demo");

        WebhookOutcome outcome = service.handle(
            call("push", token, push("develop", SHA), "d-5"));

        assertThat(outcome.ignored()).isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsMasterWhenDefaultBranchIsConvention() {
        String token = tokens.tokenFor("hook-demo");
        stubCreatedBuild();

        WebhookOutcome outcome = service.handle(
            call("push", token, push("master", SHA), "d-6"));

        assertThat(outcome.ignored()).isFalse();
    }

    @Test
    void rejectsMasterWhenDefaultBranchIsExplicit() {
        project.setDefaultBranch("develop");
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("master", SHA), "d-7")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresDuplicateDelivery() {
        when(deliveries.tryRecord(1L, "d-8")).thenReturn(false);
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-8")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresCommitThatAlreadySucceeded() {
        when(successfulBuilds.existsFor(1L, SHA)).thenReturn(true);
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-9")).ignored())
            .isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBuildAlreadyRunning() {
        when(buildService.create(anyLong(), any(), any(), anyString()))
            .thenThrow(ApiException.conflict("BUILD_ALREADY_RUNNING", "同项目已有构建在跑"));
        String token = tokens.tokenFor("hook-demo");

        assertThat(service.handle(call("push", token, push("main", SHA), "d-10")).ignored())
            .isTrue();
    }

    @Test
    void forgetsDeliveryWhenBuildCreationFails() {
        when(buildService.create(anyLong(), any(), any(), anyString()))
            .thenThrow(ApiException.conflict("PREFLIGHT_FAILED", "docker 未就绪"));
        String token = tokens.tokenFor("hook-demo");

        assertThatThrownBy(() -> service.handle(call("push", token, push("main", SHA), "d-11")))
            .isInstanceOf(ApiException.class);

        verify(deliveries).forget(1L, "d-11");
    }

    @Test
    void ignoresDeletedBranchPush() {
        String token = tokens.tokenFor("hook-demo");
        String body = """
            {"ref":"refs/heads/main","after":"%s","deleted":true}
            """.formatted(SHA);

        assertThat(service.handle(call("push", token, body, "d-12")).ignored()).isTrue();
        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void returnsNotFoundForUnknownSlug() {
        assertThatThrownBy(() -> service.handle(new WebhookInvocation("ghost", "t",
            new WebhookHeaders("push", null, "d-13", null), push("main", SHA).getBytes())))
            .isInstanceOf(ApiException.class)
            .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo("PROJECT_NOT_FOUND"));
    }
}
```

- [ ] **Step 3: 写失败测试（`WebhookDeliveryStoreIT`）**

`webhook_delivery` 由 M3 的 V2 建好，这里只验证"唯一键冲突即重复"。

```java
package com.local.cicd.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class WebhookDeliveryStoreIT extends AbstractIntegrationTest {

    @Autowired
    WebhookDeliveryStore store;

    @Autowired
    ProjectRepository projects;

    private long project(String slug) {
        Project p = new Project();
        p.setName(slug);
        p.setSlug(slug);
        p.setRepoUrl("https://example.com/" + slug + ".git");
        return projects.save(p).getId();
    }

    @Test
    void recordsOnlyOncePerProjectAndDelivery() {
        long id = project("hook-dup");

        assertThat(store.tryRecord(id, "delivery-a")).isTrue();
        assertThat(store.tryRecord(id, "delivery-a")).isFalse();
        assertThat(store.tryRecord(id, "delivery-b")).isTrue();
    }

    @Test
    void forgetAllowsRetry() {
        long id = project("hook-forget");

        assertThat(store.tryRecord(id, "delivery-c")).isTrue();
        store.forget(id, "delivery-c");
        assertThat(store.tryRecord(id, "delivery-c")).isTrue();
    }

    @Test
    void scopesDeliveriesPerProject() {
        long a = project("hook-scope-a");
        long b = project("hook-scope-b");

        assertThat(store.tryRecord(a, "same-id")).isTrue();
        assertThat(store.tryRecord(b, "same-id")).isTrue();
    }
}
```

- [ ] **Step 4: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=GitHubPushParserTest,WebhookServiceTest,WebhookDeliveryStoreIT`
Expected: 编译失败（webhook 包下的类型都不存在）

- [ ] **Step 5: 写数据载体与异常**

`WebhookHeaders.java`：

```java
package com.local.cicd.webhook;

public record WebhookHeaders(String event, String signature256, String deliveryId,
                             String gitlabEventUuid) {
}
```

`WebhookInvocation.java`：

```java
package com.local.cicd.webhook;

/** 一次 webhook 调用的全部输入；body 保持原始字节，验签必须用它。 */
public record WebhookInvocation(String slug, String token, WebhookHeaders headers, byte[] body) {
}
```

`WebhookEvent.java`：

```java
package com.local.cicd.webhook;

public record WebhookEvent(String branch, String commitSha, String commitMessage,
                           String pusher, boolean deleted) {
}
```

`WebhookOutcome.java`：

```java
package com.local.cicd.webhook;

public record WebhookOutcome(boolean ignored, Long buildId, Integer buildNo) {

    public static WebhookOutcome ignored() {
        return new WebhookOutcome(true, null, null);
    }

    public static WebhookOutcome triggered(long buildId, int buildNo) {
        return new WebhookOutcome(false, buildId, buildNo);
    }
}
```

`WebhookPayloadException.java`：

```java
package com.local.cicd.webhook;

public class WebhookPayloadException extends RuntimeException {
    public WebhookPayloadException(String message) {
        super(message);
    }

    public WebhookPayloadException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

- [ ] **Step 6: 写 `WebhookDeliveryIds` 与 `GitHubPushParser`**

`WebhookDeliveryIds.java`：

```java
package com.local.cicd.webhook;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 投递幂等 id：优先用平台头发，缺失时用 payload 摘要兜底（同一 payload 重放仍会去重）。 */
public final class WebhookDeliveryIds {

    private static final int MAX_LENGTH = 64;

    private WebhookDeliveryIds() {
    }

    public static String of(WebhookHeaders headers, byte[] body) {
        String explicit = firstNonBlank(headers.deliveryId(), headers.gitlabEventUuid());
        if (explicit != null) {
            String trimmed = explicit.trim();
            return trimmed.length() > MAX_LENGTH ? trimmed.substring(0, MAX_LENGTH) : trimmed;
        }
        return "h-" + hex(body).substring(0, 46);
    }

    private static String hex(byte[] body) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(body == null ? new byte[0] : body);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
```

`GitHubPushParser.java`：

```java
package com.local.cicd.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class GitHubPushParser {

    private static final Pattern SHA = Pattern.compile("[0-9a-f]{7,40}");
    private static final Pattern ZERO_SHA = Pattern.compile("0{7,40}");
    private static final String HEADS_PREFIX = "refs/heads/";
    private static final int MAX_MESSAGE = 512;
    private static final int MAX_PUSHER = 100;

    private final ObjectMapper mapper;

    public GitHubPushParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public WebhookEvent parse(byte[] body) {
        if (body == null || body.length == 0) {
            throw new WebhookPayloadException("webhook body 为空");
        }
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (IOException e) {
            throw new WebhookPayloadException("webhook body 不是合法 JSON", e);
        }
        if (root == null || !root.isObject()) {
            throw new WebhookPayloadException("webhook body 不是 JSON 对象");
        }

        String ref = text(root, "ref");
        String after = text(root, "after");
        boolean deleted = root.path("deleted").asBoolean(false)
            || (after != null && ZERO_SHA.matcher(after).matches());

        String branch = ref != null && ref.startsWith(HEADS_PREFIX)
            ? ref.substring(HEADS_PREFIX.length())
            : null;

        String sha = after != null && SHA.matcher(after).matches() ? after : null;
        if (!deleted && sha == null) {
            throw new WebhookPayloadException("push 事件缺少合法的 after 提交号");
        }

        String message = firstLine(text(root.path("head_commit"), "message"));
        String pusher = firstNonBlank(
            truncate(text(root.path("pusher"), "name"), MAX_PUSHER),
            truncate(text(root.path("sender"), "login"), MAX_PUSHER));

        return new WebhookEvent(branch, sha, truncate(message, MAX_MESSAGE), pusher, deleted);
    }

    private static String firstLine(String value) {
        if (value == null) {
            return null;
        }
        int cut = value.indexOf('\n');
        String line = cut < 0 ? value : value.substring(0, cut);
        return line.strip();
    }

    private static String text(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value = node.asText();
        return value.isBlank() ? null : value;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null ? first : second;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
```

- [ ] **Step 7: 写去重、短路查询与启动适配**

`WebhookDeliveryStore.java`：

```java
package com.local.cicd.webhook;

import java.time.LocalDateTime;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * webhook_delivery 只在 M6 写。刻意不加 @Transactional：走 autocommit，
 * 唯一键冲突不会污染上层的 JPA 事务，也不需要 REQUIRES_NEW 那种绕路写法。
 */
@Component
public class WebhookDeliveryStore {

    private static final String INSERT = """
        INSERT INTO webhook_delivery (project_id, delivery_id, received_at)
        VALUES (?, ?, ?)
        """;

    private static final String DELETE = """
        DELETE FROM webhook_delivery WHERE project_id = ? AND delivery_id = ?
        """;

    private final JdbcTemplate jdbc;

    public WebhookDeliveryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true = 首次投递；false = 重复投递（唯一键冲突） */
    public boolean tryRecord(long projectId, String deliveryId) {
        try {
            jdbc.update(INSERT, projectId, deliveryId, LocalDateTime.now());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /** 构建创建失败时撤销记账，让 GitHub 的重投有意义。 */
    public void forget(long projectId, String deliveryId) {
        jdbc.update(DELETE, projectId, deliveryId);
    }
}
```

`SuccessfulBuildLookup.java`：

```java
package com.local.cicd.webhook;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 只读查询，不扩展 M3 的 BuildRepository：M6 不拥有 build 表，也不想和 M3 的接口定义打架。
 * 若 M3 的列名不同，只改这一条 SQL。
 */
@Component
public class SuccessfulBuildLookup {

    private static final String SQL = """
        SELECT COUNT(*) FROM build
        WHERE project_id = ? AND commit_sha = ? AND status = 'SUCCESS'
        """;

    private final JdbcTemplate jdbc;

    public SuccessfulBuildLookup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean existsFor(long projectId, String commitSha) {
        if (commitSha == null) {
            return false;
        }
        Integer count = jdbc.queryForObject(SQL, Integer.class, projectId, commitSha);
        return count != null && count > 0;
    }
}
```

`WebhookBuildLauncher.java`：

```java
package com.local.cicd.webhook;

import com.local.cicd.build.Build;
import com.local.cicd.build.BuildRequest;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.project.Project;
import org.springframework.stereotype.Component;

/** M6 唯一调用 BuildService 的地方：M3 签名若变，只改这个类。 */
@Component
public class WebhookBuildLauncher {

    private final BuildService buildService;

    public WebhookBuildLauncher(BuildService buildService) {
        this.buildService = buildService;
    }

    public Build launch(Project project, WebhookEvent event) {
        return buildService.create(
            project.getId(),
            new BuildRequest(event.branch(), event.commitSha(), null),
            TriggerType.WEBHOOK,
            event.pusher() == null ? "webhook" : event.pusher());
    }
}
```

`tagPush` 传 `null`：显式 `true/false` 是"本次覆盖"，`null` 才是"用项目约定"——符合 `null = 用约定`。

- [ ] **Step 8: 写 `WebhookService`**

```java
package com.local.cicd.webhook;

import com.local.cicd.build.Build;
import com.local.cicd.common.ApiException;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.project.ProjectSettingsResolver;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);

    private static final String PUSH_EVENT = "push";
    private static final String MASTER = "master";
    private static final int MAX_LOG_FIELD = 200;

    private final ProjectRepository projects;
    private final ProjectSettingsResolver settingsResolver;
    private final WebhookTokens tokens;
    private final SignatureVerifier signatures;
    private final GitHubPushParser parser;
    private final WebhookDeliveryStore deliveries;
    private final SuccessfulBuildLookup successfulBuilds;
    private final WebhookBuildLauncher launcher;

    public WebhookService(ProjectRepository projects, ProjectSettingsResolver settingsResolver,
                          WebhookTokens tokens, SignatureVerifier signatures,
                          GitHubPushParser parser, WebhookDeliveryStore deliveries,
                          SuccessfulBuildLookup successfulBuilds, WebhookBuildLauncher launcher) {
        this.projects = projects;
        this.settingsResolver = settingsResolver;
        this.tokens = tokens;
        this.signatures = signatures;
        this.parser = parser;
        this.deliveries = deliveries;
        this.successfulBuilds = successfulBuilds;
        this.launcher = launcher;
    }

    public WebhookOutcome handle(WebhookInvocation call) {
        String slug = call.slug();
        Project project = projects.findBySlug(slug)
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND", "项目不存在: " + slug));

        if (!tokens.matches(project.getSlug(), call.token())) {
            log.warn("webhook 拒绝 slug={} reason=token delivery={}",
                project.getSlug(), safe(call.headers().deliveryId()));
            throw unauthorized();
        }

        String signature = call.headers().signature256();
        if (signature != null
            && !signatures.verifyGitHub(call.body(), signature, tokens.tokenFor(project.getSlug()))) {
            log.warn("webhook 拒绝 slug={} reason=signature delivery={}",
                project.getSlug(), safe(call.headers().deliveryId()));
            throw unauthorized();
        }

        String event = call.headers().event();
        if (event == null || !PUSH_EVENT.equals(event.trim().toLowerCase(Locale.ROOT))) {
            log.info("webhook 忽略 slug={} reason=not_push event={}",
                project.getSlug(), safe(event));
            return WebhookOutcome.ignored();
        }

        WebhookEvent push = parser.parse(call.body());
        if (push.deleted() || push.branch() == null) {
            log.info("webhook 忽略 slug={} reason={}", project.getSlug(),
                push.deleted() ? "deleted_ref" : "not_branch_ref");
            return WebhookOutcome.ignored();
        }
        if (!acceptedBranches(project).contains(push.branch())) {
            log.info("webhook 忽略 slug={} reason=branch branch={}",
                project.getSlug(), safe(push.branch()));
            return WebhookOutcome.ignored();
        }

        String deliveryId = WebhookDeliveryIds.of(call.headers(), call.body());
        if (!deliveries.tryRecord(project.getId(), deliveryId)) {
            log.info("webhook 忽略 slug={} reason=duplicate delivery={}",
                project.getSlug(), safe(deliveryId));
            return WebhookOutcome.ignored();
        }

        if (successfulBuilds.existsFor(project.getId(), push.commitSha())) {
            log.info("webhook 忽略 slug={} reason=commit_already_built commit={}",
                project.getSlug(), shortSha(push.commitSha()));
            return WebhookOutcome.ignored();
        }

        Build build;
        try {
            build = launcher.launch(project, push);
        } catch (ApiException e) {
            if ("BUILD_ALREADY_RUNNING".equals(e.code())) {
                log.info("webhook 忽略 slug={} reason=already_running", project.getSlug());
                return WebhookOutcome.ignored();
            }
            deliveries.forget(project.getId(), deliveryId);
            throw e;
        } catch (RuntimeException e) {
            deliveries.forget(project.getId(), deliveryId);
            throw e;
        }

        log.info("webhook 触发 slug={} branch={} commit={} buildNo={}",
            project.getSlug(), push.branch(), shortSha(push.commitSha()), build.getBuildNo());
        return WebhookOutcome.triggered(build.getId(), build.getBuildNo());
    }

    /**
     * 显式配了 default_branch 就只认它；没配（用约定）时 main 与 master 都收，
     * 与 M2 的 "main 不存在则 master" checkout 回退保持一致。
     */
    private Set<String> acceptedBranches(Project project) {
        String configured = project.getDefaultBranch();
        if (configured != null && !configured.isBlank()) {
            return Set.of(configured.trim());
        }
        return Set.of(settingsResolver.resolve(project, null).branch(), MASTER);
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "WEBHOOK_UNAUTHORIZED",
            "webhook 校验失败");
    }

    private static String shortSha(String sha) {
        return sha == null || sha.length() <= 7 ? sha : sha.substring(0, 7);
    }

    /** 日志字段清洗：去控制字符、截断，避免请求头被用作日志注入载体。 */
    private static String safe(String value) {
        if (value == null) {
            return "-";
        }
        StringBuilder out = new StringBuilder(value.length());
        for (char c : value.toCharArray()) {
            out.append(c < 0x20 || c == 0x7f ? '_' : c);
            if (out.length() >= MAX_LOG_FIELD) {
                break;
            }
        }
        return out.toString();
    }
}
```

**注意 `unauthorized()` 的 message 是固定文案**：不回显 token、不拼接请求头，避免 401 响应体变成泄漏渠道。

- [ ] **Step 9: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=GitHubPushParserTest,WebhookServiceTest,WebhookDeliveryStoreIT`
Expected: PASS（`GitHubPushParserTest` 5 个、`WebhookServiceTest` 12 个、`WebhookDeliveryStoreIT` 3 个）

`WebhookDeliveryStoreIT` 需要 M3 的 V2 已落地（`webhook_delivery` 存在）。若 M3 尚未合并，先跳过该 IT（`-Dtest='!WebhookDeliveryStoreIT'`），在 M3 合并后补跑，不要为此在 M6 里另建表。

- [ ] **Step 10: Commit**

```bash
git add backend/src/main/java/com/local/cicd/webhook backend/src/test/java/com/local/cicd/webhook
git commit -m "feat: push 事件解析、投递去重与 webhook 构建触发决策"
```

---

### Task 3: Webhook 控制器与项目 Webhook 地址

**Files:**
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookController.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookExceptionHandler.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/WebhookConfigController.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/dto/IgnoredResponse.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/dto/AcceptedResponse.java`
- Create: `backend/src/main/java/com/local/cicd/webhook/dto/WebhookConfigResponse.java`
- Test: `backend/src/test/java/com/local/cicd/webhook/WebhookControllerIT.java`

**Interfaces:**
- Consumes: `WebhookService`（Task 2）、`ProjectService.get(long)`（M1）、`WebhookTokens`（Task 1）、`SettingsService.effective()`（Task 6）、`ProjectSettingsResolver`（M1）
- Produces:
  - `POST /api/webhooks/{slug}/{token}` → 200 `{"ignored":true}` / 200 `{"accepted":true,"buildId":..,"buildNo":..}` / 401 / 404 / 400
  - `GET /api/projects/{id}/webhook` → `WebhookConfigResponse(url, path, token, branch, absolute)`
  - `WebhookExceptionHandler`：只作用于 `WebhookController` 的 400

**原始 body 的取法（必须照抄，不要"优化"）：**

```java
public ResponseEntity<?> receive(..., @RequestBody(required = false) byte[] body)
```

- `byte[]` 由 `ByteArrayHttpMessageConverter` 读写，支持任意 `Content-Type`（`*/*`），不会经过 Jackson，字节与 GitHub 发出的完全一致。
- 若写成 `@RequestBody JsonNode body`，Jackson 会先解析，之后无论怎么 `writeValueAsBytes` 都不能保证与原文字节相同（字段顺序、空白、数字格式、Unicode 转义都会变），HMAC 必然失败。
- 若将来有人在过滤器/拦截器里读 body，必须改用 `ContentCachingRequestWrapper`；在此之前**不要**引入任何读 body 的切面。
- 控制器里**不要**打印 `token` 路径变量、`X-Hub-Signature-256`、整个请求头。要观测就打 `slug` 与 `deliveryId`（`WebhookService` 已经这么做了）。

**nginx 免认证（部署注意事项，必须写进运维文档）：**

```nginx
# 统一认证若用 auth_basic：server 级会被子 location 继承，所以这里必须显式关掉
# 统一认证若用 auth_request：nginx 没有 "off" 写法，必须保证它只写在 location / 里，
#   本 location 用 ^~ 前缀匹配，请求永远不会落到 location /，因此不会触发认证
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

三条硬要求：`^~` 前缀（不被正则 location 抢走）、`auth_basic off`（若用 basic）、`access_log off`（token 在 URL 里）。另外建议对该 location 加 `limit_req`（见 Task 7 遗留风险）。

- [ ] **Step 1: 写失败测试（`WebhookControllerIT`）**

```java
package com.local.cicd.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.local.cicd.build.Build;
import com.local.cicd.build.BuildService;
import com.local.cicd.build.TriggerType;
import com.local.cicd.support.AbstractIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class WebhookControllerIT extends AbstractIntegrationTest {

    private static final String SHA = "9f1c2b3d4e5f60718293a4b5c6d7e8f901234567";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @MockBean
    BuildService buildService;

    private long projectId;
    private String slug;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        reset(buildService);
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(77L);
        when(build.getBuildNo()).thenReturn(3);
        when(buildService.create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString()))
            .thenReturn(build);

        String created = mvc.perform(post("/api/projects")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Hook " + UUID.randomUUID()
                    + "\",\"repoUrl\":\"https://example.com/hook.git\",\"defaultBranch\":\"main\"}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        projectId = mapper.readTree(created).get("id").asLong();
        slug = mapper.readTree(created).get("slug").asText();

        String config = mvc.perform(get("/api/projects/" + projectId + "/webhook"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.branch").value("main"))
            .andReturn().getResponse().getContentAsString();
        token = mapper.readTree(config).get("token").asText();
        org.assertj.core.api.Assertions.assertThat(token).hasSize(32);
    }

    /** 用字节数组喂 MockMvc：content(String) 会按容器默认字符集转码，破坏原始字节。 */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postHook(
            String pathToken, String body) {
        return post("/api/webhooks/" + slug + "/" + pathToken)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body.getBytes(StandardCharsets.UTF_8));
    }

    private String push(String branch) {
        return """
            {"ref":"refs/heads/%s","after":"%s","deleted":false,
             "head_commit":{"message":"feat: webhook\\n\\nbody"},"pusher":{"name":"octocat"}}
            """.formatted(branch, SHA);
    }

    private String sign(byte[] body) throws Exception {
        return "sha256=" + java.util.HexFormat.of().formatHex(
            SignatureVerifier.hmac(body, token));
    }

    @Test
    void rejectsWrongToken() throws Exception {
        mvc.perform(postHook("wrong-token", push("main")))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("WEBHOOK_UNAUTHORIZED"));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void rejectsBadSignatureEvenWithCorrectToken() throws Exception {
        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-Hub-Signature-256", "sha256=" + "0".repeat(64))
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("WEBHOOK_UNAUTHORIZED"));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void acceptsValidSignatureOverRawBytes() throws Exception {
        byte[] body = push("main").getBytes(StandardCharsets.UTF_8);

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-Hub-Signature-256", sign(body))
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true))
            .andExpect(jsonPath("$.buildId").value(77))
            .andExpect(jsonPath("$.buildNo").value(3));

        verify(buildService, times(1)).create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString());
    }

    @Test
    void triggersBuildWithTokenOnly() throws Exception {
        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true));
    }

    @Test
    void ignoresNonPushEvent() throws Exception {
        mvc.perform(postHook(token, "{\"zen\":\"Keep it simple.\"}")
                .header("X-GitHub-Event", "ping"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void ignoresBranchMismatch() throws Exception {
        mvc.perform(postHook(token, push("develop"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", UUID.randomUUID().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, never()).create(anyLong(), any(), any(), anyString());
    }

    @Test
    void deduplicatesSameDelivery() throws Exception {
        String delivery = UUID.randomUUID().toString();

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", delivery))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accepted").value(true));

        mvc.perform(postHook(token, push("main"))
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", delivery))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ignored").value(true));

        verify(buildService, times(1)).create(anyLong(), any(), eq(TriggerType.WEBHOOK), anyString());
    }

    @Test
    void rejectsEmptyBodyWith400() throws Exception {
        mvc.perform(post("/api/webhooks/" + slug + "/" + token)
                .contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void returns404ForUnknownSlug() throws Exception {
        mvc.perform(post("/api/webhooks/ghost/" + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(push("main").getBytes(StandardCharsets.UTF_8)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("PROJECT_NOT_FOUND"));
    }

    @Test
    void exposesWebhookUrlWithToken() throws Exception {
        String body = mvc.perform(get("/api/projects/" + projectId + "/webhook"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.path").value("/api/webhooks/" + slug + "/" + token))
            .andExpect(jsonPath("$.token").value(token))
            .andReturn().getResponse().getContentAsString();

        org.assertj.core.api.Assertions.assertThat(mapper.readTree(body).get("url").asText())
            .endsWith("/api/webhooks/" + slug + "/" + token);
    }
}
```

`@MockBean` 让 `BuildService` 变成 mock：webhook 走完决策后不会真的起构建线程，IT 只验证 HTTP 语义与去重落库。

- [ ] **Step 2: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=WebhookControllerIT`
Expected: 编译失败（控制器与 DTO 不存在）

- [ ] **Step 3: 写 DTO**

`dto/IgnoredResponse.java`：

```java
package com.local.cicd.webhook.dto;

public record IgnoredResponse(boolean ignored) {
}
```

`dto/AcceptedResponse.java`：

```java
package com.local.cicd.webhook.dto;

public record AcceptedResponse(boolean accepted, Long buildId, Integer buildNo) {
}
```

`dto/WebhookConfigResponse.java`：

```java
package com.local.cicd.webhook.dto;

/**
 * @param url      展示给用户的完整地址；serverBaseUrl 未配置时退回相对路径
 * @param path     相对路径，始终可用
 * @param token    同时也是 GitHub 侧 "Secret" 要填的值
 * @param branch   当前接受的默认分支（约定场景显示 main）
 * @param absolute url 是否为绝对地址
 */
public record WebhookConfigResponse(String url, String path, String token, String branch,
                                    boolean absolute) {
}
```

- [ ] **Step 4: 写控制器**

`WebhookController.java`：

```java
package com.local.cicd.webhook;

import com.local.cicd.webhook.dto.AcceptedResponse;
import com.local.cicd.webhook.dto.IgnoredResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/webhooks")
public class WebhookController {

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    /**
     * 这个端点免认证（nginx 显式跳过统一认证），token / 签名是唯一防线。
     * body 用 byte[] 接收：HMAC 必须对原始字节验签，不能让 Jackson 先解析。
     */
    @PostMapping("/{slug}/{token}")
    public ResponseEntity<?> receive(
            @PathVariable String slug,
            @PathVariable String token,
            @RequestHeader(value = "X-GitHub-Event", required = false) String githubEvent,
            @RequestHeader(value = "X-GitHub-Delivery", required = false) String githubDelivery,
            @RequestHeader(value = "X-Hub-Signature-256", required = false) String signature,
            @RequestHeader(value = "X-Gitlab-Event-UUID", required = false) String gitlabUuid,
            @RequestBody(required = false) byte[] body) {

        WebhookOutcome outcome = service.handle(new WebhookInvocation(slug, token,
            new WebhookHeaders(githubEvent, signature, githubDelivery, gitlabUuid), body));

        if (outcome.ignored()) {
            return ResponseEntity.ok(new IgnoredResponse(true));
        }
        return ResponseEntity.ok(new AcceptedResponse(true, outcome.buildId(), outcome.buildNo()));
    }
}
```

`WebhookExceptionHandler.java`（作用域限定在 webhook 控制器，避免动 M1 的全局处理器）：

```java
package com.local.cicd.webhook;

import com.local.cicd.common.ApiError;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = WebhookController.class)
public class WebhookExceptionHandler {

    /** payload 坏掉属于客户端问题，用既有错误码 VALIDATION_FAILED，不新增错误码。 */
    @ExceptionHandler(WebhookPayloadException.class)
    public ResponseEntity<ApiError> handlePayload(WebhookPayloadException e) {
        return ResponseEntity.badRequest()
            .body(new ApiError(400, "VALIDATION_FAILED", e.getMessage()));
    }
}
```

`WebhookConfigController.java`：

```java
package com.local.cicd.webhook;

import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectService;
import com.local.cicd.project.ProjectSettingsResolver;
import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import com.local.cicd.webhook.dto.WebhookConfigResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{id}/webhook")
public class WebhookConfigController {

    private final ProjectService projectService;
    private final ProjectSettingsResolver settingsResolver;
    private final SettingsService settingsService;
    private final WebhookTokens tokens;

    public WebhookConfigController(ProjectService projectService,
                                   ProjectSettingsResolver settingsResolver,
                                   SettingsService settingsService, WebhookTokens tokens) {
        this.projectService = projectService;
        this.settingsResolver = settingsResolver;
        this.settingsService = settingsService;
        this.tokens = tokens;
    }

    /** 只读，走前置统一认证；返回的 token 就是 GitHub 侧要填的 Secret。 */
    @GetMapping
    public WebhookConfigResponse get(@PathVariable long id) {
        Project project = projectService.get(id);
        String token = tokens.tokenFor(project.getSlug());
        String path = "/api/webhooks/" + project.getSlug() + "/" + token;
        EffectiveSettings current = settingsService.effective();
        String base = current.serverBaseUrl();
        boolean absolute = base != null && !base.isBlank();
        return new WebhookConfigResponse(
            absolute ? base + path : path,
            path,
            token,
            settingsResolver.resolve(project, null).branch(),
            absolute);
    }
}
```

该端点已登记进 `_shared-contract.md` §4，实现时不要改路径与响应字段名。

- [ ] **Step 5: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=WebhookControllerIT`
Expected: PASS（10 个用例）。若 `returns404ForUnknownSlug` 因全局异常处理把它变成 500，检查 `ApiException` 是 M1 的 `GlobalExceptionHandler` 处理的（它应该已经覆盖）。

- [ ] **Step 6: 手工验一次真 GitHub 格式的请求**

```powershell
$slug = "hook-demo"; $token = "<从 GET /api/projects/1/webhook 拿到的 token>"
$body = '{"ref":"refs/heads/main","after":"9f1c2b3d4e5f60718293a4b5c6d7e8f901234567","head_commit":{"message":"feat: x"},"pusher":{"name":"octocat"}}'
$bytes = [Text.Encoding]::UTF8.GetBytes($body)
$hmac = [Security.Cryptography.HMACSHA256]::new([Text.Encoding]::UTF8.GetBytes($token))
$sig = "sha256=" + ([BitConverter]::ToString($hmac.ComputeHash($bytes)) -replace '-','').ToLower()
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/webhooks/$slug/$token" `
  -ContentType "application/json" -Body $bytes `
  -Headers @{ "X-GitHub-Event" = "push"; "X-Hub-Signature-256" = $sig; "X-GitHub-Delivery" = [guid]::NewGuid().ToString() }
```

Expected: `accepted=True`，随后 `GET /api/builds?projectId=1` 里出现一条 `triggerType=WEBHOOK` 的构建。重发同一条命令（换一个 Delivery id）应返回 `ignored=True`（同 commit 已有构建）。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/webhook backend/src/test/java/com/local/cicd/webhook/WebhookControllerIT.java
git commit -m "feat: webhook 端点（原始字节验签）与项目 webhook 地址接口"
```

---

### Task 4: 重推 tag

**Files:**
- Modify: `backend/src/main/java/com/local/cicd/git/GitService.java`
- Create: `backend/src/main/java/com/local/cicd/build/RetagService.java`
- Create: `backend/src/main/java/com/local/cicd/build/RetagController.java`
- Create: `backend/src/main/java/com/local/cicd/build/dto/RetagResponse.java`
- Test: `backend/src/test/java/com/local/cicd/build/GitTagRepushTest.java`
- Test: `backend/src/test/java/com/local/cicd/build/RetagControllerIT.java`

**Interfaces:**
- Consumes: `GitService`（M2）、`PushStatus`/`GitAuth`（M2）、`CredentialService.loadSecret` + `CredentialRepository`（M1）、`BuildRepository`（M3）
- Produces:
  - `GitService.repushTag(String slug, String repoUrl, String tag, String commitSha, String message, GitAuth auth) : PushStatus`
  - `RetagService.retag(long buildId) : RetagResponse`
  - `RetagResponse(String tag, PushStatus status, String message)`
  - `POST /api/builds/{id}/retag` → **永远 200**（除非构建不存在返回 404）

**为什么从镜像推、不回工作区推。** S3 的 tag 是打在一次性工作区里的，工作区随时可能被清理（本计划 Task 5 正是清理它）。`repos/{slug}.git` 是永久的，且在 `clone --mirror` 时已把 `origin` 指向真实仓库——但**不要**用 `git push origin`（mirror 仓库的 `remote.origin.mirror=true` 会把 push 语义变成 `--mirror`）。正确做法是显式给 URL：`git --git-dir=<mirror> push <repoUrl> refs/tags/<tag>`。

**为什么失败也返 200。** 前端点"重推"是一次可重试的运维动作，失败原因（SSH key 失效、保护分支、网络）要展示给用户，不该让 axios 抛 500。契约已经定死 `200 {tag,status,message}`，异常路径一律降级成 `status=FAILED`。

**tag 名与 commit 从 `build` 表读**，不重新算——重推必须是"推同一个 tag"，重新计算会拿到新的 `NN`，那就不是重推了。

- [ ] **Step 1: 写失败测试（`GitTagRepushTest`，真实 git）**

```java
package com.local.cicd.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.exec.CommandResolver;
import com.local.cicd.exec.ProcessCommandRunner;
import com.local.cicd.exec.ToolProperties;
import com.local.cicd.git.CloneResult;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitException;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PomVersionReader;
import com.local.cicd.git.PushStatus;
import com.local.cicd.support.GitFixture;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GitTagRepushTest {

    private static final String KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";

    private GitService service(Path home) {
        return new GitService(new ProcessCommandRunner(),
            new CommandResolver(new ToolProperties(null, null, null)),
            new PomVersionReader(), new CicdProperties(home.toString(), KEY));
    }

    private static String remoteTags(Path mirror) throws Exception {
        Process process = new ProcessBuilder("git", "--git-dir", mirror.toString(), "tag", "-l")
            .redirectErrorStream(true).start();
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    @Test
    void createsTagInMirrorAndPushesWhenWorkspaceIsGone() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);
            CloneResult clone = git.prepareWorkspace(
                1L, "retag", fixture.remote.toString(), "main", null, GitAuth.none());
            Path workspace = clone.workspace();

            // 模拟"工作区已被清理"：tag 只在远端出现过，镜像里还没有
            PushStatus status = git.repushTag("retag", fixture.remote.toString(),
                "v1.0.0-261201-07", clone.commitSha(), "build #1", GitAuth.none());

            assertThat(status).isEqualTo(PushStatus.PUSHED);
            assertThat(remoteTags(fixture.remote)).contains("v1.0.0-261201-07");
            assertThat(remoteTags(home.resolve("repos/retag.git"))).contains("v1.0.0-261201-07");
            assertThat(workspace).exists();
        }
    }

    @Test
    void isIdempotentWhenTagAlreadyInMirror() throws Exception {
        try (GitFixture fixture = GitFixture.create("1.0.0")) {
            Path home = Files.createTempDirectory("cicd-home-");
            GitService git = service(home);
            CloneResult clone = git.prepareWorkspace(
                1L, "retag2", fixture.remote.toString(), "main", null, GitAuth.none());

            assertThat(git.repushTag("retag2", fixture.remote.toString(), "v1.0.0-261201-08",
                clone.commitSha(), "first", GitAuth.none())).isEqualTo(PushStatus.PUSHED);
            assertThat(git.repushTag("retag2", fixture.remote.toString(), "v1.0.0-261201-08",
                clone.commitSha(), "second", GitAuth.none())).isEqualTo(PushStatus.PUSHED);

            assertThat(remoteTags(fixture.remote)).contains("v1.0.0-261201-08");
        }
    }

    @Test
    void failsWhenMirrorIsMissing() throws Exception {
        Path home = Files.createTempDirectory("cicd-home-");

        assertThatThrownBy(() -> service(home).repushTag("nope",
            "https://example.com/nope.git", "v1.0.0-261201-09", "abc1234", "x", GitAuth.none()))
            .isInstanceOf(GitException.class)
            .hasMessageContaining("镜像");
    }
}
```

`repushTag` 在成功时返回 `PUSHED`，失败时抛 `GitException`——**这一层抛异常是正确的**，由 `RetagService` 负责降级成 `status=FAILED` 的 200 响应（M2 的 `pushTag` 是"不抛异常"约定，两个方法语义不同，别混）。

- [ ] **Step 2: 写失败测试（`RetagControllerIT`）**

`BuildRepository` 与 `ProjectRepository` 用 `@MockBean` 替换，避免依赖 M3 的 `build` 表列全集；`GitService` 也 mock，只验 HTTP 语义与降级行为。

```java
package com.local.cicd.build;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.git.GitException;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.support.AbstractIntegrationTest;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

class RetagControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    @MockBean
    BuildRepository builds;

    @MockBean
    ProjectRepository projects;

    @MockBean
    GitService gitService;

    @BeforeEach
    void setUp() {
        reset(builds, projects, gitService);

        Project project = new Project();
        project.setId(1L);
        project.setName("Retag Demo");
        project.setSlug("retag-demo");
        project.setRepoUrl("https://example.com/retag.git");
        when(projects.findById(1L)).thenReturn(Optional.of(project));
    }

    private Build buildWithTag() {
        Build build = mock(Build.class);
        when(build.getId()).thenReturn(42L);
        when(build.getProjectId()).thenReturn(1L);
        when(build.getBuildNo()).thenReturn(5);
        when(build.getTagName()).thenReturn("v1.2.0-261201-01");
        when(build.getImageRef()).thenReturn("shop:1.2.0");
        when(build.getCommitSha()).thenReturn("9f1c2b3d4e5f60718293a4b5c6d7e8f901234567");
        return build;
    }

    @Test
    void returns404ForUnknownBuild() throws Exception {
        when(builds.findById(999L)).thenReturn(Optional.empty());

        mvc.perform(post("/api/builds/999/retag"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("BUILD_NOT_FOUND"));
    }

    @Test
    void reportsPushedAs200() throws Exception {
        when(builds.findById(42L)).thenReturn(Optional.of(buildWithTag()));
        when(gitService.repushTag(anyString(), anyString(), anyString(), anyString(),
            anyString(), any())).thenReturn(PushStatus.PUSHED);

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tag").value("v1.2.0-261201-01"))
            .andExpect(jsonPath("$.status").value("PUSHED"))
            .andExpect(jsonPath("$.message").value("已推送"));
    }

    @Test
    void reportsFailedAs200InsteadOfThrowing() throws Exception {
        when(builds.findById(42L)).thenReturn(Optional.of(buildWithTag()));
        when(gitService.repushTag(anyString(), anyString(), anyString(), anyString(),
            anyString(), any())).thenThrow(new GitException("推送 tag 失败: 保护分支"));

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tag").value("v1.2.0-261201-01"))
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("保护分支")));
    }

    @Test
    void reportsFailedWhenBuildHasNoTag() throws Exception {
        Build build = mock(Build.class);
        when(build.getTagName()).thenReturn(null);
        when(builds.findById(42L)).thenReturn(Optional.of(build));

        mvc.perform(post("/api/builds/42/retag"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("没有 tag")));
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=GitTagRepushTest,RetagControllerIT`
Expected: 编译失败（`repushTag` / `RetagService` 不存在）

- [ ] **Step 4: 给 `GitService` 加重推方法**

在 `GitService` 内追加（`home`、`runner`、`resolver`、`authArgs` 都已存在；`exec(...)` 用 M2 修正后的两参形态 `exec(spec, "message")`）：

```java
    private static final Duration PUSH_TIMEOUT = Duration.ofMinutes(2);

    /**
     * 从本地镜像重推已有 tag：工作区已被清理时仍然可用。
     * 显式给仓库 URL 而不是 "origin"——clone --mirror 出来的仓库带 remote.origin.mirror=true，
     * 走 "origin" 会把 push 语义悄悄变成 --mirror。
     */
    public PushStatus repushTag(String slug, String repoUrl, String tag, String commitSha,
                                String message, GitAuth auth) {
        Path mirror = home.resolve("repos").resolve(slug + ".git");
        if (!Files.isDirectory(mirror)) {
            throw new GitException("本地镜像不存在，无法重推: " + slug);
        }
        if (!tagExists(mirror, tag)) {
            if (commitSha == null || commitSha.isBlank()) {
                throw new GitException("镜像与构建记录里都找不到 tag " + tag + " 对应的提交");
            }
            exec(gitDirSpec(mirror, auth, "tag", "-a", tag, commitSha, "-m", message),
                "在镜像里重建 tag 失败: " + tag);
        }
        CommandResult result = runner.run(
            gitDirSpec(mirror, auth, "push", repoUrl, "refs/tags/" + tag), line -> { });
        if (result.success()) {
            return PushStatus.PUSHED;
        }
        String detail = result.timedOut() ? "命令超时" : "退出码 " + result.exitCode();
        throw new GitException("推送 tag 失败: " + tag + " (" + detail + ")\n" + result.output());
    }

    private boolean tagExists(Path mirror, String tag) {
        CommandResult result = runner.run(CommandSpec.of(home,
            resolver.git(), "--git-dir", mirror.toString(), "rev-parse", "--verify",
            "refs/tags/" + tag), line -> { });
        return result.success();
    }

    /** git 全局参数顺序：-c 必须在子命令之前；--git-dir 让裸镜像仓库可直接操作。 */
    private CommandSpec gitDirSpec(Path mirror, GitAuth auth, String... args) {
        List<String> argv = new ArrayList<>();
        argv.add(resolver.git());
        argv.addAll(authArgs(auth));
        argv.add("-c");
        argv.add("user.name=cicd");
        argv.add("-c");
        argv.add("user.email=cicd@local");
        argv.add("--git-dir");
        argv.add(mirror.toString());
        argv.addAll(List.of(args));
        return new CommandSpec(argv, home, java.util.Map.of(), PUSH_TIMEOUT);
    }
```

`-c user.name / user.email` 是必需的：裸镜像仓库没有 committer 身份，`git tag -a` 会去猜主机名，在无 hostname 的容器里直接失败。

- [ ] **Step 5: 写 `RetagService` 与控制器**

`dto/RetagResponse.java`：

```java
package com.local.cicd.build.dto;

import com.local.cicd.git.PushStatus;

public record RetagResponse(String tag, PushStatus status, String message) {
}
```

`RetagService.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import com.local.cicd.common.ApiException;
import com.local.cicd.git.GitAuth;
import com.local.cicd.git.GitService;
import com.local.cicd.git.PushStatus;
import com.local.cicd.project.Project;
import com.local.cicd.project.ProjectRepository;
import com.local.cicd.registry.Credential;
import com.local.cicd.registry.CredentialRepository;
import com.local.cicd.registry.CredentialService;
import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class RetagService {

    private static final Logger log = LoggerFactory.getLogger(RetagService.class);
    private static final int MAX_MESSAGE = 800;

    private static final String CLEAR_WARNING = """
        UPDATE build_stage SET status = 'SUCCESS', message = ?, finished_at = ?
        WHERE build_id = ? AND stage = 'TAG' AND status = 'WARNING'
        """;

    private final BuildRepository builds;
    private final ProjectRepository projects;
    private final CredentialRepository credentials;
    private final CredentialService credentialService;
    private final GitService git;
    private final JdbcTemplate jdbc;

    public RetagService(BuildRepository builds, ProjectRepository projects,
                        CredentialRepository credentials, CredentialService credentialService,
                        GitService git, JdbcTemplate jdbc) {
        this.builds = builds;
        this.projects = projects;
        this.credentials = credentials;
        this.credentialService = credentialService;
        this.git = git;
        this.jdbc = jdbc;
    }

    /** 任何推送失败都降级成 status=FAILED 的正常响应，不抛异常。 */
    public RetagResponse retag(long buildId) {
        Build build = builds.findById(buildId)
            .orElseThrow(() -> ApiException.notFound("BUILD_NOT_FOUND", "构建不存在: " + buildId));

        String tag = build.getTagName();
        if (tag == null || tag.isBlank()) {
            return new RetagResponse(null, PushStatus.FAILED,
                "该构建没有 tag（TAG 阶段被跳过或失败）");
        }

        Project project = projects.findById(build.getProjectId())
            .orElseThrow(() -> ApiException.notFound("PROJECT_NOT_FOUND",
                "项目不存在: " + build.getProjectId()));

        String message = "build #" + build.getBuildNo()
            + (build.getImageRef() == null ? "" : " " + build.getImageRef());

        try {
            PushStatus status = git.repushTag(project.getSlug(), project.getRepoUrl(), tag,
                build.getCommitSha(), message, authFor(project));
            if (status == PushStatus.PUSHED) {
                clearTagWarning(buildId, "重推成功: " + tag);
                return new RetagResponse(tag, PushStatus.PUSHED, "已推送");
            }
            return new RetagResponse(tag, status, "未推送");
        } catch (RuntimeException e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("重推 tag 失败 build={} tag={} err={}", buildId, tag, detail);
            return new RetagResponse(tag, PushStatus.FAILED, truncate(detail));
        }
    }

    private GitAuth authFor(Project project) {
        Long credentialId = project.getGitCredentialId();
        if (credentialId == null) {
            return GitAuth.none();
        }
        Credential credential = credentials.findById(credentialId)
            .orElseThrow(() -> ApiException.notFound("CREDENTIAL_NOT_FOUND",
                "Git 凭证不存在: " + credentialId));
        return new GitAuth(credential.getType(), credential.getUsername(),
            credentialService.loadSecret(credentialId));
    }

    /** 只把 TAG 阶段的 WARNING 翻成 SUCCESS，不动构建终态（那是 M3 状态机的领地）。 */
    private void clearTagWarning(long buildId, String message) {
        try {
            jdbc.update(CLEAR_WARNING, message, LocalDateTime.now(), buildId);
        } catch (RuntimeException e) {
            log.warn("更新 TAG 阶段状态失败 build={} err={}", buildId, e.getMessage());
        }
    }

    private static String truncate(String value) {
        return value.length() <= MAX_MESSAGE ? value : value.substring(0, MAX_MESSAGE);
    }
}
```

`RetagController.java`：

```java
package com.local.cicd.build;

import com.local.cicd.build.dto.RetagResponse;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/builds/{id}/retag")
public class RetagController {

    private final RetagService service;

    public RetagController(RetagService service) {
        this.service = service;
    }

    @PostMapping
    public RetagResponse retag(@PathVariable long id) {
        return service.retag(id);
    }
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=GitTagRepushTest,RetagControllerIT`
Expected: PASS（`GitTagRepushTest` 3 个、`RetagControllerIT` 4 个）

若 `GitTagRepushTest` 报 `fatal: not a git repository`，说明 `--git-dir` 与 `-c` 的先后顺序被改动过，恢复成 `git -c ... -c ... --git-dir <mirror> <subcommand>`。

- [ ] **Step 7: Commit**

```bash
git add backend/src/main/java/com/local/cicd/git/GitService.java \
        backend/src/main/java/com/local/cicd/build \
        backend/src/test/java/com/local/cicd/build/GitTagRepushTest.java \
        backend/src/test/java/com/local/cicd/build/RetagControllerIT.java
git commit -m "feat: 从本地镜像重推 tag（失败降级为 200 FAILED）"
```

---

### Task 5: 清理任务（日志与工作区）

**Files:**
- Modify: `backend/src/main/java/com/local/cicd/common/PathGuard.java`
- Test: `backend/src/test/java/com/local/cicd/common/PathGuardTest.java`（追加）
- Create: `backend/src/main/java/com/local/cicd/retention/RetentionReport.java`
- Create: `backend/src/main/java/com/local/cicd/retention/ActiveBuildLogs.java`
- Create: `backend/src/main/java/com/local/cicd/retention/RetentionService.java`
- Create: `backend/src/main/java/com/local/cicd/retention/RetentionScheduler.java`
- Create: `backend/src/main/java/com/local/cicd/retention/RetentionConfig.java`
- Test: `backend/src/test/java/com/local/cicd/retention/RetentionServiceTest.java`

**Interfaces:**
- Consumes: `CicdProperties`（M1/M3）、`SettingsService.effective()`（Task 6）、`PathGuard`（M1）
- Produces:
  - `PathGuard.isInside(Path base, Path candidate) : boolean`、`PathGuard.requireInside(Path base, Path candidate) : Path`
  - `RetentionService.runOnce() : RetentionReport`
  - `RetentionReport(int deletedLogs, int deletedWorkspaces, List<String> errors)`
  - `ActiveBuildLogs.paths() : Set<Path>`

**规则（写死，不要"顺手优化"）：**

| 对象 | 判定 | 保护 |
|---|---|---|
| `logs/{slug}/{buildNo}.log` | `mtime` 早于 `now - logRetentionDays` | 状态为 `QUEUED`/`RUNNING` 的构建日志永不删；非 `.log` 文件不碰 |
| `workspaces/{slug}/{buildNo}/` | 按 `buildNo` **数值倒序**保留最近 `workspaceRetention` 个，其余删 | 目录名不是纯数字的一律跳过（可能是人手放的调试产物）；`repos/`、`deploy/` 永不进入遍历范围 |
| `deploy/{slug}/` | **永不删除** | 代码里显式判断 `deploy` 前缀并拒绝 |

`mtime` 只用于日志（"多久没动过"语义天然合适）；工作区按 `buildNo` 排序而不是 `mtime`——`git clone` 出来的目录里文件时间会被 checkout 重置，用 `mtime` 会误删刚建的、留下老的。

- [ ] **Step 1: 追加失败测试（`PathGuardTest`）**

```java
    @Test
    void requireInsideAcceptsAbsoluteChildAndRejectsEverythingElse() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThat(PathGuard.isInside(root, root.resolve("logs/demo/1.log"))).isTrue();
        assertThat(PathGuard.isInside(root, root)).isFalse();
        assertThat(PathGuard.isInside(root, root.resolve("../etc/passwd"))).isFalse();
        assertThat(PathGuard.requireInside(root, root.resolve("logs/demo/1.log")))
            .isEqualTo(root.resolve("logs/demo/1.log"));
    }

    @Test
    void requireInsideRejectsTheBaseDirectoryItself() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThatThrownBy(() -> PathGuard.requireInside(root, root))
            .isInstanceOf(ApiException.class)
            .hasMessageContaining("越界");
    }

    @Test
    void requireInsideRejectsSiblingWithSharedPrefix() {
        Path root = Path.of("/srv/cicd").toAbsolutePath();

        assertThatThrownBy(() -> PathGuard.requireInside(root, Path.of("/srv/cicd-backup/x")))
            .isInstanceOf(ApiException.class);
    }
```

- [ ] **Step 2: 写失败测试（`RetentionServiceTest`）**

```java
package com.local.cicd.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.local.cicd.common.CicdProperties;
import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetentionServiceTest {

    private static final String KEY = "dGVzdC1rZXktMzItYnl0ZXMtbG9uZy1mb3ItYWVzMjU2ISE=";

    @TempDir
    Path home;

    private RetentionService service(int logDays, int workspaceKeep, Set<Path> active) {
        SettingsService settings = mock(SettingsService.class);
        when(settings.effective()).thenReturn(
            new EffectiveSettings(2, logDays, workspaceKeep, "", "Asia/Shanghai"));
        return new RetentionService(new CicdProperties(home.toString(), KEY), settings,
            () -> active);
    }

    private Path file(Path path, int daysAgo) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, "x");
        Files.setLastModifiedTime(path,
            FileTime.from(Instant.now().minus(daysAgo, ChronoUnit.DAYS)));
        return path;
    }

    @Test
    void deletesOnlyExpiredLogs() throws Exception {
        Path old = file(home.resolve("logs/demo/1.log"), 40);
        Path fresh = file(home.resolve("logs/demo/2.log"), 1);

        RetentionReport report = service(30, 5, Set.of()).runOnce();

        assertThat(report.deletedLogs()).isEqualTo(1);
        assertThat(old).doesNotExist();
        assertThat(fresh).exists();
    }

    @Test
    void keepsLogsOfQueuedAndRunningBuilds() throws Exception {
        Path active = file(home.resolve("logs/demo/3.log"), 40).toAbsolutePath().normalize();

        RetentionReport report = service(30, 5, Set.of(active)).runOnce();

        assertThat(report.deletedLogs()).isZero();
        assertThat(active).exists();
    }

    @Test
    void ignoresFilesThatAreNotLogs() throws Exception {
        Path note = file(home.resolve("logs/demo/README.md"), 400);

        service(30, 5, Set.of()).runOnce();

        assertThat(note).exists();
    }

    @Test
    void keepsNewestWorkspacesByBuildNumber() throws Exception {
        for (int buildNo = 1; buildNo <= 7; buildNo++) {
            Files.createDirectories(home.resolve("workspaces/demo/" + buildNo));
        }

        RetentionReport report = service(30, 3, Set.of()).runOnce();

        assertThat(report.deletedWorkspaces()).isEqualTo(4);
        assertThat(home.resolve("workspaces/demo/1")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/4")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/5")).exists();
        assertThat(home.resolve("workspaces/demo/6")).exists();
        assertThat(home.resolve("workspaces/demo/7")).exists();
    }

    @Test
    void sortsBuildNumbersNumericallyNotLexically() throws Exception {
        for (int buildNo = 1; buildNo <= 12; buildNo++) {
            Files.createDirectories(home.resolve("workspaces/demo/" + buildNo));
        }

        service(30, 2, Set.of()).runOnce();

        assertThat(home.resolve("workspaces/demo/11")).exists();
        assertThat(home.resolve("workspaces/demo/12")).exists();
        assertThat(home.resolve("workspaces/demo/9")).doesNotExist();
    }

    @Test
    void neverDeletesDeployOrReposOrUnknownWorkspaceEntries() throws Exception {
        Path deployConfig = file(home.resolve("deploy/demo/config/application-prod.yml"), 400);
        Path mirrorHead = file(home.resolve("repos/demo.git/HEAD"), 400);
        Path manual = Files.createDirectories(home.resolve("workspaces/demo/manual-notes"));
        Files.createDirectories(home.resolve("workspaces/demo/1"));
        Files.createDirectories(home.resolve("workspaces/demo/2"));

        RetentionReport report = service(1, 1, Set.of()).runOnce();

        assertThat(report.deletedWorkspaces()).isEqualTo(1);
        assertThat(deployConfig).exists();
        assertThat(mirrorHead).exists();
        assertThat(manual).exists();
        assertThat(home.resolve("workspaces/demo/1")).doesNotExist();
        assertThat(home.resolve("workspaces/demo/2")).exists();
    }

    @Test
    void isNoOpOnEmptyHome() {
        RetentionReport report = service(30, 5, Set.of()).runOnce();

        assertThat(report.deletedLogs()).isZero();
        assertThat(report.deletedWorkspaces()).isZero();
        assertThat(report.errors()).isEmpty();
    }
}
```

- [ ] **Step 3: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=PathGuardTest,RetentionServiceTest`
Expected: 编译失败（`requireInside` / `RetentionService` 不存在）

- [ ] **Step 4: 给 `PathGuard` 加绝对路径校验**

`PathGuard` 追加（保留原有 `resolveInside` 不动，M1 的调用点与测试必须继续通过）：

```java
    /** 绝对路径形态的越界判断：candidate 必须严格位于 base 之下（不含 base 本身）。 */
    public static boolean isInside(Path base, Path candidate) {
        if (base == null || candidate == null) {
            return false;
        }
        Path normalizedBase = base.toAbsolutePath().normalize();
        Path normalizedCandidate = candidate.toAbsolutePath().normalize();
        return normalizedCandidate.startsWith(normalizedBase)
            && !normalizedCandidate.equals(normalizedBase);
    }

    public static Path requireInside(Path base, Path candidate) {
        if (!isInside(base, candidate)) {
            throw ApiException.badRequest("INVALID_PATH",
                "路径越界: " + candidate + " 必须位于 " + base);
        }
        return candidate.toAbsolutePath().normalize();
    }
```

`startsWith` 是按路径段比较的，`/srv/cicd-backup` 不会命中 `/srv/cicd`，`requireInsideRejectsSiblingWithSharedPrefix` 这条用例就是在钉死这一点。

- [ ] **Step 5: 写清理实现**

`RetentionReport.java`：

```java
package com.local.cicd.retention;

import java.util.List;

public record RetentionReport(int deletedLogs, int deletedWorkspaces, List<String> errors) {

    public RetentionReport {
        errors = List.copyOf(errors);
    }

    public boolean clean() {
        return errors.isEmpty();
    }
}
```

`ActiveBuildLogs.java`（接口 + 包内 JDBC 实现，测试用 lambda 替代）：

```java
package com.local.cicd.retention;

import com.local.cicd.common.CicdProperties;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 正在写入的构建日志：清理时必须放过，否则 SSE 会读到已被删除的 inode。 */
public interface ActiveBuildLogs {
    Set<Path> paths();
}

@Component
class JdbcActiveBuildLogs implements ActiveBuildLogs {

    private static final String SQL = """
        SELECT log_path FROM build
        WHERE status IN ('QUEUED', 'RUNNING') AND log_path IS NOT NULL
        """;

    private final JdbcTemplate jdbc;

    JdbcActiveBuildLogs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Set<Path> paths() {
        return jdbc.queryForList(SQL, String.class).stream()
            .map(value -> Path.of(value).toAbsolutePath().normalize())
            .collect(Collectors.toUnmodifiableSet());
    }
}
```

`RetentionService.java`：

```java
package com.local.cicd.retention;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.common.PathGuard;
import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class RetentionService {

    private static final Logger log = LoggerFactory.getLogger(RetentionService.class);

    private static final Pattern BUILD_NO_DIR = Pattern.compile("\\d{1,9}");
    private static final String LOG_SUFFIX = ".log";

    private final Path home;
    private final Path deployRoot;
    private final SettingsService settings;
    private final ActiveBuildLogs activeLogs;

    public RetentionService(CicdProperties properties, SettingsService settings,
                            ActiveBuildLogs activeLogs) {
        this.home = Path.of(properties.home()).toAbsolutePath().normalize();
        this.deployRoot = home.resolve("deploy");
        this.settings = settings;
        this.activeLogs = activeLogs;
    }

    public RetentionReport runOnce() {
        EffectiveSettings current = settings.effective();
        List<String> errors = new ArrayList<>();

        int deletedLogs = purgeLogs(current.logRetentionDays(), errors);
        int deletedWorkspaces = purgeWorkspaces(current.workspaceRetention(), errors);

        RetentionReport report = new RetentionReport(deletedLogs, deletedWorkspaces, errors);
        log.info("保留策略清理完成: 日志={} 工作区={} 失败={}",
            deletedLogs, deletedWorkspaces, errors.size());
        return report;
    }

    private int purgeLogs(int retentionDays, List<String> errors) {
        Path logsRoot = home.resolve("logs");
        if (!Files.isDirectory(logsRoot)) {
            return 0;
        }
        Instant cutoff = Instant.now().minus(Math.max(1, retentionDays), ChronoUnit.DAYS);
        Set<Path> active = activeLogs.paths();
        int deleted = 0;

        for (Path projectDir : children(logsRoot, errors)) {
            for (Path candidate : children(projectDir, errors)) {
                if (!Files.isRegularFile(candidate)
                    || !candidate.getFileName().toString().endsWith(LOG_SUFFIX)) {
                    continue;
                }
                Path normalized = candidate.toAbsolutePath().normalize();
                if (active.contains(normalized) || !olderThan(normalized, cutoff)) {
                    continue;
                }
                if (deleteFile(normalized, logsRoot, errors)) {
                    deleted++;
                }
            }
        }
        return deleted;
    }

    private int purgeWorkspaces(int retention, List<String> errors) {
        Path workspacesRoot = home.resolve("workspaces");
        if (!Files.isDirectory(workspacesRoot)) {
            return 0;
        }
        int keep = Math.max(1, retention);
        int deleted = 0;

        for (Path projectDir : children(workspacesRoot, errors)) {
            List<Path> builds = new ArrayList<>();
            for (Path candidate : children(projectDir, errors)) {
                if (Files.isDirectory(candidate)
                    && BUILD_NO_DIR.matcher(candidate.getFileName().toString()).matches()) {
                    builds.add(candidate);
                }
                // 非数字目录一律不碰：可能是人为放进去的调试产物，删错比留脏更糟
            }
            builds.sort(Comparator.comparingInt(
                p -> Integer.parseInt(p.getFileName().toString())));

            int keepFrom = Math.max(0, builds.size() - keep);
            for (int i = 0; i < keepFrom; i++) {
                if (deleteTree(builds.get(i), workspacesRoot, errors)) {
                    deleted++;
                }
            }
        }
        return deleted;
    }

    private boolean deleteFile(Path target, Path base, List<String> errors) {
        try {
            guard(target, base);
            Files.deleteIfExists(target);
            return true;
        } catch (IOException | RuntimeException e) {
            errors.add(describe(target) + ": " + e.getMessage());
            return false;
        }
    }

    private boolean deleteTree(Path dir, Path base, List<String> errors) {
        try {
            guard(dir, base);
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            errors.add(describe(dir) + ": " + e.getMessage());
            return false;
        }
    }

    /** 三道闸门：在 CICD_HOME 下、在本次清理的基目录下、不是 deploy。任何一条不满足就拒绝。 */
    private void guard(Path target, Path base) {
        PathGuard.requireInside(home, target);
        PathGuard.requireInside(base, target);
        if (target.toAbsolutePath().normalize().startsWith(deployRoot)) {
            throw ApiException.badRequest("INVALID_PATH", "拒绝删除部署目录: " + target);
        }
    }

    /** Files.walk 默认不跟随符号链接，删到链接本身即止，不会穿到 CICD_HOME 外面。 */
    private List<Path> children(Path dir, List<String> errors) {
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.toList();
        } catch (IOException e) {
            errors.add(describe(dir) + ": " + e.getMessage());
            return List.of();
        }
    }

    private static boolean olderThan(Path file, Instant cutoff) {
        try {
            FileTime time = Files.getLastModifiedTime(file);
            return time.toInstant().isBefore(cutoff);
        } catch (IOException e) {
            return false;
        }
    }

    /** 只记相对 CICD_HOME 的路径，日志里不出现宿主机的绝对路径。 */
    private String describe(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        return normalized.startsWith(home) ? home.relativize(normalized).toString() : "<outside>";
    }
}
```

`RetentionScheduler.java` 与 `RetentionConfig.java`：

```java
package com.local.cicd.retention;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "cicd.retention-enabled", havingValue = "true",
    matchIfMissing = true)
public class RetentionScheduler {

    private static final Logger log = LoggerFactory.getLogger(RetentionScheduler.class);

    private final RetentionService service;

    public RetentionScheduler(RetentionService service) {
        this.service = service;
    }

    /** 每天 03:30（服务器本地时区）。cron 可通过 cicd.retention-cron 覆盖。 */
    @Scheduled(cron = "${cicd.retention-cron:0 30 3 * * *}")
    public void daily() {
        RetentionReport report = service.runOnce();
        if (!report.clean()) {
            log.warn("保留策略有失败项: {}", report.errors());
        }
    }
}
```

```java
package com.local.cicd.retention;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class RetentionConfig {
}
```

- [ ] **Step 6: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=PathGuardTest,RetentionServiceTest`
Expected: PASS（`PathGuardTest` 6 个、`RetentionServiceTest` 7 个）

- [ ] **Step 7: 确认 `@EnableScheduling` 不破坏上下文启动**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT`
Expected: PASS。这一条专门用来抓"忘记加 `@EnableScheduling`"或"`RetentionScheduler` 的依赖在测试配置下缺失"导致的 `ApplicationContext` 启动失败。`@Scheduled` 的 cron 是 03:30，测试窗口不会真的触发清理。

- [ ] **Step 8: Commit**

```bash
git add backend/src/main/java/com/local/cicd/common/PathGuard.java \
        backend/src/main/java/com/local/cicd/retention \
        backend/src/test/java/com/local/cicd/common/PathGuardTest.java \
        backend/src/test/java/com/local/cicd/retention/RetentionServiceTest.java
git commit -m "feat: 日志与工作区保留策略清理（绝不触碰 deploy）"
```

---

### Task 6: 全局设置接口与 V3 迁移

**Files:**
- Create: `backend/src/main/resources/db/migration/mysql/V3__settings.sql`
- Create: `backend/src/main/resources/db/migration/h2/V3__settings.sql`
- Create: `backend/src/main/java/com/local/cicd/settings/SettingsRow.java`
- Create: `backend/src/main/java/com/local/cicd/settings/SettingsRepository.java`
- Create: `backend/src/main/java/com/local/cicd/settings/SettingsValues.java`
- Create: `backend/src/main/java/com/local/cicd/settings/EffectiveSettings.java`
- Create: `backend/src/main/java/com/local/cicd/settings/SettingsService.java`
- Create: `backend/src/main/java/com/local/cicd/settings/SettingsController.java`
- Create: `backend/src/main/java/com/local/cicd/settings/dto/SettingsRequest.java`
- Create: `backend/src/main/java/com/local/cicd/settings/dto/SettingsResponse.java`
- Test: `backend/src/test/java/com/local/cicd/settings/SettingsControllerIT.java`
- Test: `backend/src/test/java/com/local/cicd/support/SchemaSmokeIT.java`（追加 `settings` 断言）

**Interfaces:**
- Consumes: `CicdProperties`（M1/M3 扩展后的 8 参数版本）
- Produces:
  - `EffectiveSettings(int maxConcurrentBuilds, int logRetentionDays, int workspaceRetention, String serverBaseUrl, String tagTimezone)`（禁止 null 的运行期视图）
  - `SettingsService.effective() : EffectiveSettings`、`view() : SettingsResponse`、`update(SettingsRequest) : SettingsResponse`
  - `GET/PUT /api/settings` → `SettingsResponse(home, stored, defaults, effective)`

**持久化位置的取舍（本计划的决定）：存 `settings` 表。** 被否决的方案：

| 方案 | 否决理由 |
|---|---|
| 写回 `application.yml` | 打包后的 jar 里是只读的；即便外部化，YAML 注释/顺序/引号都无法保证，回写必然破坏人工维护的配置；容器重建后写的内容丢失 |
| 写 `CICD_HOME/settings.properties` | 多一个"配置文件也算状态"的面，且与 `application.yml` 形成两个真相源；备份/迁移时容易只带一个 |
| 环境变量 + 重启 | 每次改并发都要重启，与"在线运维"目标冲突 |

**三级合成，`null` = 用约定：**

```
effective = stored（DB 非空值）  >  defaults（application.yml / 环境变量）  >  内置常量 2 / 30 / 5 / "" / Asia/Shanghai
```

- `stored` 全为 `null`（默认状态）时，行为与 M3 完全一致，不需要往库里插任何种子行。
- `PUT /api/settings` 是**全量替换**：字段传 `null`（或省略）= 清空该覆盖，回到环境变量那一层。前端要发完整对象，不要发 PATCH 式片段。
- 响应同时给 `stored` / `defaults` / `effective` 三份：UI 用 `defaults` 做灰色 placeholder、用 `stored` 判断"是否被覆盖"、用 `effective` 展示最终生效值。这是 AGENTS 里「解析预览」原则在全局设置上的落法。
- **运行期生效范围**：`logRetentionDays` / `workspaceRetention` / `serverBaseUrl` 立即生效（调用点每次都读 `effective()`）；`maxConcurrentBuilds` 与 `tagTimezone` 需要 M3 在调度与打 tag 时也从 `SettingsService.effective()` 读——M6 不改 M3 的代码，因此在这两个点接入之前，改它们要重启才生效。这是已知限制，写进 Task 7 的验收清单。

- [ ] **Step 1: 写迁移脚本**

`db/migration/mysql/V3__settings.sql`：

```sql
CREATE TABLE settings (
    id                    INT          NOT NULL,
    max_concurrent_builds INT          NULL,
    log_retention_days    INT          NULL,
    workspace_retention   INT          NULL,
    server_base_url       VARCHAR(300) NULL,
    tag_timezone          VARCHAR(64)  NULL,
    updated_at            DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_settings_singleton CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
```

`db/migration/h2/V3__settings.sql`（同表同列，换方言）：

```sql
CREATE TABLE settings (
    id                    INT          NOT NULL,
    max_concurrent_builds INT,
    log_retention_days    INT,
    workspace_retention   INT,
    server_base_url       VARCHAR(300),
    tag_timezone          VARCHAR(64),
    updated_at            TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_settings_singleton CHECK (id = 1)
);
```

- 单行表，`CHECK (id = 1)` 从数据库层面钉死"只有一份设置"，`SettingsService` 的常量 `ID = 1` 与它对应。
- 不插种子行：全 `null` 与"没有行"语义相同，插一行全 `NULL` 只是噪音。`PUT` 用 JPA `save` 的 merge 语义完成插入或更新。
- 列全 `NULL` 允许：`null` 就是"用约定"。
- `updated_at` 必填，由服务层写入，不依赖数据库默认值。

- [ ] **Step 2: 追加表存在性断言**

`SchemaSmokeIT` 的 `assertThat(tables).contains(...)` 里加一项 `"settings"`。

- [ ] **Step 3: 写失败测试（`SettingsControllerIT`）**

```java
package com.local.cicd.settings;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.local.cicd.support.AbstractIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class SettingsControllerIT extends AbstractIntegrationTest {

    @Autowired
    MockMvc mvc;

    /** 每个用例从"全用约定"开始，避免共享容器里的状态互相影响。 */
    @BeforeEach
    void resetOverrides() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk());
    }

    @Test
    void returnsDefaultsWithEmptyStoredValues() throws Exception {
        mvc.perform(get("/api/settings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(2))
            .andExpect(jsonPath("$.effective.logRetentionDays").value(30))
            .andExpect(jsonPath("$.effective.workspaceRetention").value(5))
            .andExpect(jsonPath("$.effective.tagTimezone").value("Asia/Shanghai"))
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").doesNotExist())
            .andExpect(jsonPath("$.home").isNotEmpty());
    }

    @Test
    void storesOverridesAndReportsThemAsEffective() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":4,"logRetentionDays":7,"workspaceRetention":2,
                 "serverBaseUrl":"http://ci.internal","tagTimezone":"UTC"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").value(4))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4))
            .andExpect(jsonPath("$.effective.logRetentionDays").value(7))
            .andExpect(jsonPath("$.effective.workspaceRetention").value(2))
            .andExpect(jsonPath("$.effective.serverBaseUrl").value("http://ci.internal"))
            .andExpect(jsonPath("$.effective.tagTimezone").value("UTC"));

        mvc.perform(get("/api/settings"))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4));
    }

    @Test
    void putReplacesWholeDocumentSoOmittedFieldsFallBack() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":4,"logRetentionDays":7}
                """))
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(4));

        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"tagTimezone":"UTC"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stored.maxConcurrentBuilds").doesNotExist())
            .andExpect(jsonPath("$.effective.maxConcurrentBuilds").value(2))
            .andExpect(jsonPath("$.effective.tagTimezone").value("UTC"));
    }

    @Test
    void stripsTrailingSlashFromBaseUrl() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"http://ci.internal/"}
                """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.effective.serverBaseUrl").value("http://ci.internal"));
    }

    @Test
    void rejectsOutOfRangeConcurrency() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"maxConcurrentBuilds":0}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rejectsUnknownTimezone() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"tagTimezone":"Mars/Olympus"}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.message").value(
                org.hamcrest.Matchers.containsString("时区")));
    }

    @Test
    void rejectsNonHttpBaseUrl() throws Exception {
        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"ftp://ci.internal"}
                """))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(put("/api/settings").contentType(MediaType.APPLICATION_JSON).content("""
                {"serverBaseUrl":"http://ci.internal/api"}
                """))
            .andExpect(status().isBadRequest());
    }
}
```

- [ ] **Step 4: 运行确认失败**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT,SettingsControllerIT`
Expected: 编译失败（`settings` 包不存在），且 `SchemaSmokeIT` 因缺 `settings` 表失败

- [ ] **Step 5: 写实体与仓库**

`SettingsRow.java`：

```java
package com.local.cicd.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "settings")
@Getter
@Setter
@NoArgsConstructor
public class SettingsRow {

    @Id
    private Integer id;

    private Integer maxConcurrentBuilds;

    private Integer logRetentionDays;

    private Integer workspaceRetention;

    @Column(length = 300)
    private String serverBaseUrl;

    @Column(length = 64)
    private String tagTimezone;

    @Column(nullable = false)
    private LocalDateTime updatedAt;
}
```

`SettingsRepository.java`：

```java
package com.local.cicd.settings;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SettingsRepository extends JpaRepository<SettingsRow, Integer> {
}
```

- [ ] **Step 6: 写值对象**

`EffectiveSettings.java`：

```java
package com.local.cicd.settings;

/** 运行期唯一读取口：所有字段已合成。serverBaseUrl 未配置时为空串。 */
public record EffectiveSettings(int maxConcurrentBuilds, int logRetentionDays,
                                int workspaceRetention, String serverBaseUrl,
                                String tagTimezone) {
}
```

`SettingsValues.java`：

```java
package com.local.cicd.settings;

/** HTTP 层的可空视图：null 一律表示"用下一层的约定"。 */
public record SettingsValues(Integer maxConcurrentBuilds, Integer logRetentionDays,
                             Integer workspaceRetention, String serverBaseUrl,
                             String tagTimezone) {

    public static SettingsValues empty() {
        return new SettingsValues(null, null, null, null, null);
    }

    public static SettingsValues from(SettingsRow row) {
        return new SettingsValues(row.getMaxConcurrentBuilds(), row.getLogRetentionDays(),
            row.getWorkspaceRetention(), row.getServerBaseUrl(), row.getTagTimezone());
    }
}
```

`dto/SettingsRequest.java`：

```java
package com.local.cicd.settings.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** 全量替换语义：字段为 null = 清空该覆盖，回到约定。 */
public record SettingsRequest(
    @Min(1) @Max(32) Integer maxConcurrentBuilds,
    @Min(1) @Max(3650) Integer logRetentionDays,
    @Min(1) @Max(100) Integer workspaceRetention,
    @Size(max = 300) String serverBaseUrl,
    @Size(max = 64) String tagTimezone
) {
}
```

`dto/SettingsResponse.java`：

```java
package com.local.cicd.settings.dto;

import com.local.cicd.settings.EffectiveSettings;
import com.local.cicd.settings.SettingsValues;

public record SettingsResponse(String home, SettingsValues stored, SettingsValues defaults,
                               EffectiveSettings effective) {
}
```

- [ ] **Step 7: 写 `SettingsService`**

```java
package com.local.cicd.settings;

import com.local.cicd.common.ApiException;
import com.local.cicd.common.CicdProperties;
import com.local.cicd.settings.dto.SettingsRequest;
import com.local.cicd.settings.dto.SettingsResponse;
import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SettingsService {

    static final int ID = 1;

    static final int FALLBACK_MAX_CONCURRENT = 2;
    static final int FALLBACK_LOG_RETENTION_DAYS = 30;
    static final int FALLBACK_WORKSPACE_RETENTION = 5;
    static final String FALLBACK_TAG_TIMEZONE = "Asia/Shanghai";

    private final SettingsRepository repository;
    private final CicdProperties properties;

    public SettingsService(SettingsRepository repository, CicdProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public SettingsResponse view() {
        SettingsValues stored = stored();
        return new SettingsResponse(home(), stored, defaults(), effectiveOf(stored));
    }

    /** 运行期读取口。单行表，一次主键查询，不做缓存（改完立刻生效比省一次查询重要）。 */
    @Transactional(readOnly = true)
    public EffectiveSettings effective() {
        return effectiveOf(stored());
    }

    @Transactional
    public SettingsResponse update(SettingsRequest request) {
        validate(request);
        SettingsRow row = repository.findById(ID).orElseGet(SettingsRow::new);
        row.setId(ID);
        row.setMaxConcurrentBuilds(request.maxConcurrentBuilds());
        row.setLogRetentionDays(request.logRetentionDays());
        row.setWorkspaceRetention(request.workspaceRetention());
        row.setServerBaseUrl(normalizeBaseUrl(request.serverBaseUrl()));
        row.setTagTimezone(trimToNull(request.tagTimezone()));
        row.setUpdatedAt(LocalDateTime.now());
        repository.save(row);
        return view();
    }

    private SettingsValues stored() {
        return repository.findById(ID).map(SettingsValues::from).orElseGet(SettingsValues::empty);
    }

    private SettingsValues defaults() {
        return new SettingsValues(
            orDefault(properties.maxConcurrentBuilds(), FALLBACK_MAX_CONCURRENT),
            orDefault(properties.logRetentionDays(), FALLBACK_LOG_RETENTION_DAYS),
            orDefault(properties.workspaceRetention(), FALLBACK_WORKSPACE_RETENTION),
            // serverBaseUrl 允许为空串（未配置）：此时 webhook 地址回落成相对路径
            orDefault(properties.serverBaseUrl(), ""),
            orDefault(properties.tagTimezone(), FALLBACK_TAG_TIMEZONE));
    }

    private EffectiveSettings effectiveOf(SettingsValues stored) {
        SettingsValues fallback = defaults();
        return new EffectiveSettings(
            pick(stored.maxConcurrentBuilds(), fallback.maxConcurrentBuilds()),
            pick(stored.logRetentionDays(), fallback.logRetentionDays()),
            pick(stored.workspaceRetention(), fallback.workspaceRetention()),
            pick(stored.serverBaseUrl(), fallback.serverBaseUrl()),
            pick(stored.tagTimezone(), fallback.tagTimezone()));
    }

    private void validate(SettingsRequest request) {
        if (request.serverBaseUrl() != null && !request.serverBaseUrl().isBlank()) {
            String normalized = normalizeBaseUrl(request.serverBaseUrl());
            try {
                URI uri = URI.create(normalized);
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                if (!scheme.equals("http") && !scheme.equals("https")) {
                    throw new IllegalArgumentException("scheme");
                }
                if (uri.getHost() == null) {
                    throw new IllegalArgumentException("host");
                }
                if (uri.getPath() != null && !uri.getPath().isEmpty() && !uri.getPath().equals("/")) {
                    throw new IllegalArgumentException("path");
                }
                if (uri.getQuery() != null) {
                    throw new IllegalArgumentException("query");
                }
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest("VALIDATION_FAILED",
                    "serverBaseUrl 必须是不带路径的 http(s) 地址，例如 https://ci.example.com");
            }
        }
        if (request.tagTimezone() != null && !request.tagTimezone().isBlank()) {
            try {
                ZoneId.of(request.tagTimezone().trim());
            } catch (java.time.DateTimeException e) {
                throw ApiException.badRequest("VALIDATION_FAILED",
                    "tagTimezone 不是合法时区: " + request.tagTimezone());
            }
        }
    }

    private static String normalizeBaseUrl(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Integer orDefault(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static int pick(Integer stored, Integer fallback) {
        return stored != null ? stored : fallback;
    }

    private static String pick(String stored, String fallback) {
        return stored != null && !stored.isBlank() ? stored : fallback;
    }

    private String home() {
        return Path.of(properties.home()).toAbsolutePath().normalize().toString();
    }
}
```

`ZoneId.of` 对未知时区抛 `DateTimeException`；不需要单独 catch `ZoneRulesException`（它是子类），也不要 `catch (A | B)` 写成父子关系，javac 会报"已被捕获的异常"。

- [ ] **Step 8: 写控制器**

```java
package com.local.cicd.settings;

import com.local.cicd.settings.dto.SettingsRequest;
import com.local.cicd.settings.dto.SettingsResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final SettingsService service;

    public SettingsController(SettingsService service) {
        this.service = service;
    }

    @GetMapping
    public SettingsResponse get() {
        return service.view();
    }

    /** PUT = 全量替换：省略的字段会被清空成"用约定"。 */
    @PutMapping
    public SettingsResponse put(@Valid @RequestBody SettingsRequest request) {
        return service.update(request);
    }
}
```

- [ ] **Step 9: 运行确认通过**

Run: `cd backend && ./mvnw -q test -Dtest=SchemaSmokeIT,SettingsControllerIT`
Expected: PASS（`SettingsControllerIT` 7 个用例）

若 Hibernate `validate` 报 `settings.id` 类型不匹配，把 DDL 的 `INT` 与实体 `Integer` 对齐（不要改 `ddl-auto`）。

- [ ] **Step 10: Commit**

```bash
git add backend/src/main/resources/db/migration/mysql/V3__settings.sql backend/src/main/resources/db/migration/h2/V3__settings.sql \
        backend/src/main/java/com/local/cicd/settings \
        backend/src/test/java/com/local/cicd/settings \
        backend/src/test/java/com/local/cicd/support/SchemaSmokeIT.java
git commit -m "feat: 全局设置表与 GET/PUT /api/settings"
```

---

### Task 7: 验收清单、部署注意事项与范围裁剪

**Files:**
- Create: `docs/ops/nginx-webhook.md`（把下面的 nginx 片段与三条硬要求落成运维文档）
- 不新增代码

- [ ] **Step 1: 跑全量测试**

Run: `cd backend && ./mvnw -q test`
Expected: 全绿。测试用 H2 内存库，不需要 Docker，也不需要外部 MySQL。

- [ ] **Step 2: 逐条走验收清单**

| # | 场景 | 期望 | 怎么验 |
|---|---|---|---|
| 1 | 正确 token + 正确签名 push 到默认分支 | 200 `{"accepted":true,...}`，出现 `triggerType=WEBHOOK` 构建 | Task 3 Step 6 的 PowerShell |
| 2 | 错误 token | 401 `WEBHOOK_UNAUTHORIZED`，无构建 | 改 URL 最后一段 |
| 3 | 正确 token + 错误签名 | 401，无构建（不得降级走 token 通道） | 把签名最后一位改掉 |
| 4 | 只有 token、无签名头 | 200 接受 | 去掉 `X-Hub-Signature-256` |
| 5 | `X-GitHub-Event: ping` | 200 `{"ignored":true}` | GitHub 保存 webhook 时的首次 ping |
| 6 | push 到非默认分支 | 200 `{"ignored":true}`，无构建 | push 到 `develop` |
| 7 | 同一 `X-GitHub-Delivery` 连发两次 | 第一次 accepted，第二次 ignored | Task 3 的 `deduplicatesSameDelivery` |
| 8 | 同一 commit 重投（不同 delivery） | 200 ignored（已有 SUCCESS） | 重发同一 payload、换 delivery id |
| 9 | 同项目已有 RUNNING 时再来 push | 200 ignored，不留残留记账 | 构建中再 push 一次 |
| 10 | 已存在 tag 的构建点重推 | 200 `{status:"PUSHED"}`，远端 tag 出现，TAG 阶段从 WARNING 变 SUCCESS | 先制造一次 push 失败（断网/改 remote），再点重推 |
| 11 | 重推时远端拒绝 | **200** `{status:"FAILED",message:"..."}`，前端能看到原因，接口不 500 | 把项目 remote 改成不存在的地址 |
| 12 | 清理：把日志 mtime 改成 40 天前 | 定时任务删掉它，`deploy/` 原封不动 | `Files.setLastModifiedTime` 或 `touch -d` |
| 13 | 清理：项目有 7 个工作区、保留数 3 | 只剩 5/6/7 | 手动建目录后触发 `runOnce()` |
| 14 | 清理：`deploy/{slug}` 里有 400 天前的配置 | 文件仍在 | 同 #12 |
| 15 | `GET /api/settings` 新库 | `stored` 为空、`effective` 等于环境变量/默认值 | 空表启动 |
| 16 | `PUT` 后再 `GET` | `stored` 与 `effective` 都变 | 改并发 4 |
| 17 | `PUT {}` | 覆盖被清空，`effective` 回到默认 | 传空对象 |
| 18 | nginx 后的 webhook | 无统一认证 401，直接 200 | 从外网 `curl` 一次 |

- [ ] **Step 3: 落 nginx 运维文档**

`docs/ops/nginx-webhook.md` 写清三件事：

1. `/api/webhooks/` 必须用 `location ^~` 前缀匹配，且**不写** `auth_basic` / `auth_request`；若认证写在 `server` 级，必须在该 location 里 `auth_basic off;`（`auth_request` 没有 off 写法，只能保证它不出现在 `server` 级）。
2. 该 location 必须 `access_log off;`——token 在 URL 路径里，默认访问日志会把凭证写进磁盘。同时上游应用日志也不打印路径与请求头。
3. 建议加 `limit_req_zone $binary_remote_addr zone=webhook:10m rate=30r/m;` + `limit_req zone=webhook burst=10 nodelay;`，把 token 暴力猜解的成本抬高（32 字符 base64url ≈ 192 bit，实际不可破，限流只是防刷）。

同时更新 `application.yml` 注释（若 M3 尚未加）：`cicd.retention-enabled`、`cicd.retention-cron` 两个可选项，默认值分别是 `true` 与 `0 30 3 * * *`。

- [ ] **Step 4: 范围裁剪（明确不做，别在实现时顺手加）**

| 不做 | 原因 |
|---|---|
| GitLab / Gitee 专属事件解析（`Push Hook`、`X-Gitlab-Token`） | 只支持 GitHub push；`X-Gitlab-Event-UUID` 仅用于去重头兜底，不做 GitLab 验签 |
| MR / PR 触发、tag push 触发、手动重建 webhook | 触发器只有 push 与 MANUAL 两种，`trigger_type` 枚举不动 |
| 多租户 / 项目级 webhook 密钥列 | token 由 `CICD_SECRET_KEY` 派生；要按项目独立轮换再加列 |
| 通知（邮件、钉钉、企业微信、回传 webhook） | 无此需求，且需要重试队列 |
| 定时构建 / cron 触发 | AGENTS「MVP 不做」 |
| webhook 重放 UI、投递历史页面 | `webhook_delivery` 只做幂等，不做展示 |
| token 轮换接口 | 只能换 `CICD_SECRET_KEY`（连带所有加密凭证） |
| 清理 docker 镜像 / 悬空卷 / 远端 registry | 本阶段只清 `logs` 与 `workspaces`；`repos` 与 `deploy` 永不自动清 |
| 日志压缩归档 | 直接删；需要归档时再说 |
| 设置的 PATCH 语义 / 部分更新 | PUT 全量替换，语义简单、与 `null = 约定` 一致 |

- [ ] **Step 5: 遗留风险（写进交付说明）**

| 风险 | 影响 | 缓解 |
|---|---|---|
| token 由 `CICD_SECRET_KEY` 派生 | 泄漏只能靠换主密钥（会连带使已存凭证失效） | token 是 192 bit 随机串，不可猜；轮换方案列入后续 |
| `maxConcurrentBuilds` / `tagTimezone` 改了要重启 | 在线改这两项不立即生效 | 需要 M3 在调度与打 tag 处改读 `SettingsService.effective()`（各一行） |
| 清理按 `buildNo` 保留工作区 | 理论上可能删到"正在运行但 buildNo 不是最大"的重跑任务的工作区 | 重跑一律分配新 `buildNo`（M3 已如此），实际不会命中 |
| 重推依赖 `repos/{slug}.git` 里还有该 commit | 若远端 force-push 且镜像已 prune，重推会失败 | 返回 `status=FAILED` + 原因，不掩盖 |
| webhook 端点无认证、无速率限制 | 可被刷，但 token 不可猜 | nginx `limit_req`（Step 3） |
| `MockMvc` 用 `content(String)` 会按容器字符集转码 | 验签测试会莫名其妙失败 | 所有 webhook 测试一律 `content(byte[])`（已在 Task 3 钉死） |

- [ ] **Step 6: Commit**

```bash
git add docs/ops/nginx-webhook.md
git commit -m "docs: webhook 免认证的 nginx 配置与 M6 验收清单"
```

---

## 交付顺序提示

1 → 2 → 3（webhook 可用）→ 4（重推）→ 5（清理）→ 6（设置）→ 7（验收）。

Task 5 的 `RetentionService` 构造依赖 `SettingsService`（Task 6），Task 3 的 `WebhookConfigController` 也依赖它。若必须提前交付清理，可在 Task 5 阶段先用 `CicdProperties` 直接取值，Task 6 落地后改成 `SettingsService.effective()`——**不要**为了绕开依赖去复制一份设置读取逻辑。
