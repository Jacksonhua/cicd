# M1 走查记录：配置域端到端 demo

- 日期：2026-12-02
- 环境：Windows + PowerShell 5.1，JDK 17（`C:\Program Files\Java\jdk-17`），H2 内存库，无 Docker
- 脚本：`demo/m1-demo.ps1`
- 目的：验证 M1 的「项目 → 变量 → 配置输出 → 解析预览」链路，以及敏感值只以脱敏形态出现在响应中

## 复现步骤

### 1. 全量测试

```powershell
cd backend
$env:JAVA_HOME = "C:\Program Files\Java\jdk-17"
.\mvnw.cmd test
```

本次结果：18 个测试类、99 个测试全部通过，0 失败 / 0 错误 / 0 跳过（Surefire 报告 `target/surefire-reports`）。

### 2. 运行 demo

```powershell
powershell -ExecutionPolicy Bypass -File demo/m1-demo.ps1
```

脚本会在后台启动 `mvnw spring-boot:run`（端口 18080），轮询 `/api/projects` 就绪后依次写入数据，最后按端口结束进程。

## 真实输出

以下为 2026-12-02 在本机实跑 `demo/m1-demo.ps1` 的原样输出（`EXIT=0`）：

```text
=== M1 demo 开始 ===
JAVA_HOME   = C:\Program Files\Java\jdk-17
后端目录    = F:\AI_project\cicd\backend
临时目录    = C:\Users\asd11\AppData\Local\Temp\m1-demo-9c9ef2be4d8947fca7bebeb0b763ec82

--- 1. 启动后端（端口 18080，H2 内存库）---
后端已就绪：http://127.0.0.1:18080

--- 2. 创建项目（中文名，验证 slug；imageName 显式指定）---
HTTP 201  id=1  name=商店 API  slug=商店-api  imageName=shop-api
CHECK 通过：中文项目名生成 slug=商店-api

--- 3. 写 3 个变量（第 3 个为敏感值）---
HTTP 200  key=spring.datasource.url  isSecret=False  hasValue=True  value=jdbc:mysql://db.example.com:3306/shop?useUnicode=true
HTTP 200  key=spring.datasource.username  isSecret=False  hasValue=True  value=shop_user
HTTP 200  key=spring.datasource.password  isSecret=True  hasValue=True  value=(null，敏感值不下发)

--- 4. 写 2 个配置输出 ---
HTTP 201  id=1  name=app-env  format=ENV  anchor=DEPLOY  targetPath=.env
HTTP 201  id=2  name=app-yml  format=YML  anchor=DEPLOY  targetPath=config/application-prod.yml

--- 5. 解析预览 /api/projects/1/preview ---
完整响应（ConvertTo-Json -Depth 10）：
{
    "slug":  "商店-api",
    "settings":  {
                     "slug":  "商店-api",
                     "branch":  "main",
                     "buildCommand":  "mvn -B -DskipTests -Dfile.encoding=UTF-8 clean package",
                     "jarGlob":  "target/*.jar",
                     "dockerfilePath":  "Dockerfile",
                     "composeFileName":  "docker-compose.yml",
                     "imageRepo":  "shop-api",
                     "tagPushEnabled":  true,
                     "deployEnabled":  true,
                     "envName":  "prod"
                 },
    "variables":  [
                      {
                          "key":  "spring.datasource.password",
                          "value":  "********",
                          "secret":  true
                      },
                      {
                          "key":  "spring.datasource.url",
                          "value":  "jdbc:mysql://db.example.com:3306/shop?useUnicode=true",
                          "secret":  false
                      },
                      {
                          "key":  "spring.datasource.username",
                          "value":  "shop_user",
                          "secret":  false
                      }
                  ],
    "files":  [
                  {
                      "name":  "app-env",
                      "format":  "ENV",
                      "anchor":  "DEPLOY",
                      "targetPath":  ".env",
                      "content":  "SPRING_DATASOURCE_PASSWORD=\"********\"\nSPRING_DATASOURCE_URL=\"jdbc:mysql://db.example.com:3306/shop?useUnicode=true\"\nSPRING_DATASOURCE_USERNAME=shop_user\n"
                  },
                  {
                      "name":  "app-yml",
                      "format":  "YML",
                      "anchor":  "DEPLOY",
                      "targetPath":  "config/application-prod.yml",
                      "content":  "spring:\n  datasource:\n    password: \u0027********\u0027\n    url: jdbc:mysql://db.example.com:3306/shop?useUnicode=true\n    username: shop_user\n"
                  }
              ]
}

逐文件内容：
--- app-env [ENV] -> .env ---
SPRING_DATASOURCE_PASSWORD="********"
SPRING_DATASOURCE_URL="jdbc:mysql://db.example.com:3306/shop?useUnicode=true"
SPRING_DATASOURCE_USERNAME=shop_user

--- app-yml [YML] -> config/application-prod.yml ---
spring:
  datasource:
    password: '********'
    url: jdbc:mysql://db.example.com:3306/shop?useUnicode=true
    username: shop_user

--- 6. 断言 ---
CHECK 通过：预览响应整体不含敏感明文 real-secret
CHECK 通过：.env 中为 SPRING_DATASOURCE_PASSWORD="********"
CHECK 通过：application-prod.yml 中为 password: '********'

=== M1 demo 通过 ===
端口 18080 已释放，无残留 java 进程。
```

## 这次走查确认了什么

- 中文项目名 `商店 API` 正常生成 slug `商店-api`；`imageName` 显式设为 `shop-api`，避免后续 M4 拒绝中文镜像名。
- 三个变量均写入成功，`hasValue` 均为 `true`；敏感变量在接口响应中 `value` 缺省，不下发明文。
- `ENV` 输出把点号 key 转成 `SPRING_DATASOURCE_*`，敏感值渲染为 `SPRING_DATASOURCE_PASSWORD="********"`。
- `YML` 输出还原层级，敏感值渲染为 `password: '********'`。
- 整个 `/preview` 响应不包含 `real-secret`（脚本对原始响应文本做了断言）。
- 脚本在 `finally` 中按端口结束 java 进程，运行结束后 18080 已释放。

## 备注

- PowerShell 5.1 向 `curl.exe` 直接传含双引号的 JSON 会被吞掉，脚本统一先把 body 写入临时文件，再用 `--data-binary "@file"` 提交。
- demo 使用 H2 内存库，进程退出即清空；重复运行每次都是干净数据（脚本未做清理，是因为内存库本身不落盘）。
- 脚本文件保存为 UTF-8 with BOM，确保 PowerShell 5.1 正确解析中文项目名。

## 生产库实跑（MySQL 8.0.37）

2026-12-02 补充：用真实 MySQL 重跑了同一套流程，验证 H2 之外的生产路径。

- 连接：`jdbc:mysql://localhost:3306/cicd`，用户 `cicd`
- 方式：`SPRING_PROFILES_ACTIVE=prod` + `SPRING_DATASOURCE_*` 环境变量，`demo/m1-demo.ps1` 原样执行（脚本继承环境变量）

结果：

```text
Flyway  : Successfully applied 1 migration to schema `cicd`, now at version v1
Hibernate validate: 通过（应用正常启动，无类型不匹配）
API     : GET /api/projects -> 200
Demo    : EXIT=0，slug=商店-api，预览断言全部通过
```

落库核对：

```text
project           id=1  slug=商店-api  image_name=shop-api
project_variable  3 条，value_enc 全部以 v1: 开头
config_output     app-env(ENV/DEPLOY/.env)、app-yml(YML/DEPLOY/config/application-prod.yml)
flyway_history    version=1  success=1
tag_sequence      seq_day 列类型为 varchar(6)
```

这一步确认了三件 H2 测试覆盖不到的事：MySQL 版 DDL 语法与索引可用、实体与 DDL 在 `ddl-auto=validate` 下对齐、预览链路在真库上输出一致。