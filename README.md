# 图书管理与个人阅读工作台（java-book-manager）

一个基于 Spring Boot 的图书管理与阅读同步后端。项目提供账号认证、个人书架、馆藏图书管理，以及电子书目录、阅读进度和摘录笔记的同步接口；同时保留了早期用 Java 控制台实现的课程设计版本。

本仓库只包含后端代码、SQL 脚本与测试，不包含前端页面和 EPUB 文件。

## 功能

- **账号**：注册、登录、查询当前用户、登出、撤销全部令牌。密码使用 BCrypt 哈希保存；登录签发随机 Bearer 令牌，有效期 7 天，服务端只保存令牌的 SHA-256 摘要。
  - 登录失败限流：按「用户名（忽略大小写）+ 客户端 IP」维度，15 分钟固定窗口内最多 5 次失败；第 6 次及锁定期内返回 `429`，JSON 含 `retryAfter` / `retryAfterSeconds` / `retryAfterUnit`，并带 `Retry-After` 响应头。锁定期内即使密码正确也拒绝，成功登录清除该键。
  - 全局限流：每个客户端 IP 每小时最多 10 次注册请求、每 15 分钟最多 60 次登录请求（含成功与失败）；数据库持久化计数可在多实例间共享，超限返回 `429`。
  - 登录时对不存在的用户名也执行一次固定的 BCrypt 校验，避免通过响应耗时枚举账号；注册冲突统一返回 `409`，不区分用户名大小写变体。
  - 每个用户最多保留 10 个活跃令牌，超出时逐出最旧的；登录签发前与每日定时任务清理过期令牌。
  - `POST /api/auth/logout-all`（需 Bearer）撤销当前用户全部令牌并返回 `{"revoked": N}`，旧令牌立即 401。
- **角色**：`users.role` 为 `reader` 或 `admin`（数据库 CHECK 约束）。注册默认 `reader`，演示账号 `demo` 初始为 `admin`（仅演示数据初始化时写入）。`/api/catalog` 的写操作（POST/PUT/DELETE）仅 `admin`（`ROLE_ADMIN`）可用，普通用户 403；读操作登录即可。
- **个人书架**：每个用户独立维护书架条目（书名、作者、分类、阅读状态、评分、配色、笔记），支持关键词搜索、状态筛选与排序。
  - 不带 `page`/`size` 时保持旧行为：返回 `BookView` 数组（前端现有用法不受影响）。
  - 带 `page` 或 `size` 任一参数时返回分页信封：`{"items":[...],"page":1,"size":20,"total":123,"totalPages":7}`；`size` 缺省 20、上限 100，`page` 从 1 开始，越界/非数字返回 400 字段错误。
  - `q` 为前缀搜索（书名、作者或拼音排序键以 `q` 开头，配合小写前缀索引）；旧参数 `query` 最多 40 个字符、8 个词，保持逐词包含匹配语义。`sort=recent|title|rating`、`status=want|reading|read`。排序与分页均在 SQL 中完成（`COUNT(*)` + `LIMIT/OFFSET`），中文标题按统一的小写拼音排序键 `title_sort` 排序，不依赖数据库 collation。
- 每个用户默认最多 1000 条书架记录和 5000 条笔记；书架条目带整数 `version`，`PUT /api/books/{id}` 返回 `ETag` 并支持可选的 `If-Match` 乐观锁，版本冲突返回 `412`。
- **馆藏图书**：书名、作者、分类、ISBN、价格、库存的增删改查。ISBN 会去除空白和连字符后统一格式并保持唯一。馆藏与个人书架是两套独立数据。标题/作者前缀检索走索引。
- **电子书目录**：内置三本公版书的元数据（爱丽丝漫游奇境、傲慢与偏见、福尔摩斯冒险史），匿名可读；登录后返回当前用户自己的阅读进度。目录只含元数据，不含正文。
- **阅读同步**：阅读进度按用户和电子书唯一保存（位置与百分比）；摘录笔记支持增删改查。所有数据按用户隔离。
- **演示数据**：`app.demo-data.enabled` 在所有运行 profile 中默认 `false`；只有显式设置 `DEMO_DATA_ENABLED=true` 时，首次启动才创建演示账号及示例书架、进度和笔记。测试配置显式开启演示数据开关。
- **数据库迁移**：Flyway 版本化迁移是唯一运行建表路径（`spring.sql.init.mode=never`），V1 基线、V2 角色/限流表/索引、V3 书架标题排序键、V4 大小写唯一用户名、前缀索引、乐观锁版本、清理与笔记索引；已有旧库通过 `baseline-on-migrate` 建立 V1 基线后执行 V2–V4，数据保留。
- **可观测性**：请求 ID 过滤器（`X-Request-Id` 回显/生成/清洗、日志带 requestId/method/path/status/durationMs、MDC 清理）；Actuator 暴露 `health`（公开）、`info`、`metrics`（仅 admin）。
- **控制台程序**：原 `Main → LibraryConsole → BookValidator → BookDaoImpl` 链路和对应测试保留，可单独连接 MySQL 使用。

## 技术栈

| 类别 | 选型 |
| --- | --- |
| 语言与构建 | Java 17（`--release 17` 编译）、Maven 3.9+ |
| 框架 | Spring Boot 3.4.4、Spring Web MVC、Spring JDBC、Spring Security、Bean Validation、Spring Boot Actuator |
| 数据库迁移 | Flyway（`flyway-core` + `flyway-mysql`，版本由 Boot BOM 管理） |
| 数据库 | 默认与测试使用 H2 2.3.232（MySQL 兼容模式）；另提供 MariaDB、MySQL 的 profile 与驱动（`mariadb-java-client`、`mysql-connector-j 9.5.0`） |
| API 文档 | springdoc-openapi 2.8.6（`springdoc-openapi-starter-webmvc-ui`），`/v3/api-docs` |
| 测试 | JUnit 5、MockMvc/随机端口集成测试、Spring Boot Test、Awaitility 风格轮询、surefire |
| 排序 | pinyin4j 2.5.1（计算书架标题排序键） |

数据访问直接使用 `JdbcTemplate` 和手写 SQL，没有引入 JPA 或其他 ORM。

架构取舍与理由记录在 [docs/adr/](docs/adr/)（0001 直接 JDBC、0002 H2 默认 + MySQL/MariaDB profile、0003 Flyway 版本化迁移）；版本变更见 [CHANGELOG.md](CHANGELOG.md)。

## 架构

```text
HTTP 请求
   │
   ▼
RequestIdFilter（@Order(HIGHEST_PRECEDENCE)：X-Request-Id 校验/生成、MDC、访问日志）
   │
   ▼
SecurityHeadersFilter（+5）──► ApiCorsFilter（+10）──► Spring Security 过滤器链（TokenAuthenticationFilter）
   │
   ▼
Controller（api/）──► Service（service/）──► JdbcTemplate ──► H2 / MariaDB / MySQL
   │
   ├── 异常与错误路由：ApiExceptionHandler / ApiErrorController ──► 统一 JSON 错误
   └── 启动期：Flyway（db/migration/V1..V4）──► 数据源；TitleSortBackfill 回填历史书架 title_sort
```

- 过滤器位于安全链之前，因此鉴权失败、CORS 拒绝等错误响应同样带有安全响应头与 `X-Request-Id`。
- 业务异常由 `ApiExceptionHandler` 统一转换为 `{"error": "...", "fields": {...}}`，不返回堆栈。
- 错误码表与字段校验口径见 [docs/errors.md](docs/errors.md)。

```text
java-book-manager/
├─ pom.xml
├─ Dockerfile / .dockerignore        多阶段构建（Maven 构建 → JRE 17 非 root 运行，带 healthcheck）
├─ docker-compose.yml / .env.example 本地一键起全栈：MySQL 8 + 应用（数据库端口只绑 127.0.0.1）
├─ .github/dependabot.yml            Maven（directory "/"）与 Docker 依赖更新
├─ .editorconfig                     跨编辑器空白、缩进与行尾约定
├─ LICENSE                           MIT
├─ db.properties.example             旧控制台连接配置示例
├─ docs/
│  ├─ API.md                         由 scripts/generate-api-docs.mjs 从 openapi.json 生成（勿手改）
│  ├─ openapi.json                   由 scripts/export-openapi.mjs 从运行中的 /v3/api-docs 导出（稳定排序）
│  ├─ errors.md                      错误码表、字段校验口径、429 契约、可观测性说明
│  ├─ perf.md                        真实 MySQL 8 上的迁移、冒烟、延迟与并发压测实测记录
│  └─ console.md                     旧控制台运行说明
├─ scripts/
│  ├─ export-openapi.mjs             启动打包后的 JAR（临时 H2），抓取并规范化 /v3/api-docs
│  ├─ generate-api-docs.mjs          从 openapi.json 生成 docs/API.md
│  └─ smoke.ps1                      对运行中的服务做 24 项接口冒烟（退出码 0/1）
├─ sql/
│  ├─ schema.sql / seed.sql          旧控制台 MySQL 脚本（library_db.books）
│  └─ legacy/schema.sql              旧 REST 建表脚本留档（不参与运行，仅兼容引导参考）
├─ src/main/resources/
│  ├─ application.yml                默认 H2 配置、Flyway、限流/令牌/演示数据开关、actuator、springdoc
│  ├─ application-mariadb.yml / application-mariadb-local.yml
│  ├─ application-mysql.yml / application-mysql-local.yml
│  └─ db/migration/
│     ├─ V1__baseline.sql            六张基础表（原 schema.sql）
│     ├─ V2__roles_indexes_login_attempts.sql  role + CHECK、login_attempts、分页/限流/清理索引
│     ├─ V3__reader_books_title_sort.sql       reader_books.title_sort 与排序索引
│     └─ V4__indexes_version_uniqueness_quotas.sql  用户名唯一、前缀索引、version、清理与笔记索引
├─ src/main/java/com/github/z3126/library/
│  ├─ ReadingWorkspaceApplication.java   REST 服务启动类（@Scheduled 启用）
│  ├─ Main.java / LibraryConsole.java    旧控制台入口与菜单
│  ├─ api/          控制器、OpenAPI 注解、统一异常处理与错误结构
│  ├─ config/       安全配置、请求 ID 过滤器、CORS、安全响应头、Jackson、OpenAPI 配置
│  ├─ security/     认证用户、令牌服务（清理/上限/撤销）、Bearer 认证过滤器
│  ├─ service/      认证、全局限流、可信代理解析、配额、书架、馆藏、电子书、阅读同步、演示数据初始化、标题排序回填
│  ├─ dto/          请求与响应对象
│  ├─ model/        旧控制台的 Book 与 BookValidator
│  ├─ dao/          旧控制台的 BookDao 与 BookDaoImpl
│  └─ util/         旧控制台的数据库连接配置
└─ src/test/java/     REST 集成测试、契约测试、单元测试与控制台测试
```

## 快速开始

环境要求：JDK 17 或更高版本（`--release 17` 编译）、Maven 3.9 或兼容版本，不需要安装数据库。

```powershell
mvn test
mvn package
java -jar target/book-manager.jar
```

- surefire 的 `argLine` 已固定 `-Dfile.encoding=UTF-8 -Dnet.bytebuddy.experimental=true`（兼容 JDK 25 上的 Mockito/Byte Buddy 测试），直接 `mvn test` 即可；测试仍以 release 17 编译。
- 服务默认监听 `8080` 端口，可用 `curl http://localhost:8080/api/health` 确认启动成功。
- 默认使用 H2 文件数据库 `./data/reading-workspace`（相对启动目录，首次启动自动创建，已在 `.gitignore` 中忽略）。
- 启动时由 Flyway 执行 `classpath:db/migration` 迁移；已存在旧表但没有 `flyway_schema_history` 的旧库会先建立 V1 基线再执行 V2–V4，不清空数据。
- `mvn package` 生成可执行 JAR：`target/book-manager.jar`。

### 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP 端口 |
| `SPRING_PROFILES_ACTIVE` | 空 | 设为 `mysql` 或 `mariadb` 使用外部数据库 |
| `DB_URL` | `jdbc:h2:file:./data/reading-workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH` | JDBC 连接串 |
| `DB_USERNAME` | `sa` | 数据库用户 |
| `DB_PASSWORD` | 空 | 数据库密码 |
| `DB_DRIVER_CLASS_NAME` | `org.h2.Driver` | JDBC 驱动类，使用 H2 时无需修改 |
| `DEMO_DATA_ENABLED` | `false` | 是否创建演示账号与示例数据（`app.demo-data.enabled`）；仅测试配置默认开启 |
| `TOKEN_MAX_PER_USER` | `10` | 每用户活跃令牌上限，超出逐出最旧（`app.tokens.max-per-user`） |
| `TOKEN_CLEANUP_CRON` | `0 30 3 * * *` | 每日清理过期令牌（Asia/Shanghai，`app.tokens.cleanup-cron`） |
| `LOGIN_LIMIT_WINDOW_SECONDS` | `900` | 登录失败限流窗口秒数（`app.login-limit.window-seconds`） |
| `LOGIN_LIMIT_MAX_FAILURES` | `5` | 窗口内最多失败次数（`app.login-limit.max-failures`） |
| `REGISTRATION_LIMIT_MAX_ATTEMPTS` | `10` | 每 IP 每小时最多注册请求数（`app.registration-limit.max-attempts`） |
| `IP_LOGIN_LIMIT_MAX_ATTEMPTS` | `60` | 每 IP 每 15 分钟最多登录请求数（`app.ip-login-limit.max-attempts`） |
| `TRUSTED_PROXIES` | 空 | 可信反向代理 IP/CIDR 列表，逗号分隔；仅来自这些地址的 `X-Forwarded-For` 会被采信 |
| `APP_CORS_ALLOWED_ORIGINS` | 本地开发来源与 `https://z3126.github.io` | 精确 CORS 来源白名单，逗号分隔；留空表示不允许跨域来源 |
| `MAX_BOOKS_PER_USER` | `1000` | 每用户书架条目上限 |
| `MAX_NOTES_PER_USER` | `5000` | 每用户笔记上限 |
| `SEARCH_QUERY_MAX_LENGTH` | `40` | 旧 `query` 搜索最大字符数 |
| `SEARCH_QUERY_MAX_TOKENS` | `8` | 旧 `query` 搜索最多词数 |
| `SHUTDOWN_TIMEOUT` | `30s` | 优雅停机等待在途请求的最长时间 |

也可以用 Spring Boot 的标准方式覆盖，例如 `java -jar target/book-manager.jar --server.port=9090 --app.demo-data.enabled=false`。

> 限流计数保存在数据库表中，进程重启不会丢失；窗口为固定窗口，窗口结束后首次尝试会重新计数。登录失败按「用户名（忽略大小写）+ 客户端 IP」计数，注册与登录 IP 配额按全局客户端 IP 计数。客户端 IP 默认取 `request.getRemoteAddr()`；只有请求来自 `TRUSTED_PROXIES` 中配置的 IP/CIDR 时，才会解析 `X-Forwarded-For` 中最靠近服务端的非可信地址。`login_attempts` 与 `auth_rate_limits` 的过期行由每日定时任务清理，登录失败表另有窗口起始时间索引。

### 演示账号

`app.demo-data.enabled=true` 时，启动时若数据库中不存在 `demo` 用户，`DemoDataInitializer` 会创建账号 `demo`（密码 `demo1234`，显示名“演示读者”，角色 `admin`），并写入 8 本书架条目以及电子书 `alice` 的一条示例进度和一条示例笔记。`demo` 已存在时整体跳过，不覆盖已有数据；新注册用户的书架、进度和笔记均为空，角色为 `reader`。

> `demo` / `demo1234` 是公开的演示账号，密码很弱，仅用于本地体验接口，不要用于存放真实数据。演示数据在所有运行 profile 中默认关闭（`DEMO_DATA_ENABLED=false`）；只有显式开启时才创建。

示例书架共 8 本：想读 3 本、在读 2 本、已读 3 本。

| 书名 | 作者 | 分类 | 状态 | 评分 |
| --- | --- | --- | --- | --- |
| 被讨厌的勇气 | 岸见一郎、古贺史健 | 心理 | 在读 | — |
| 献给阿尔吉侬的花束 | 丹尼尔·凯斯 | 小说 | 已读 | 5 |
| 代码整洁之道 | Robert C. Martin | 计算机 | 在读 | — |
| 小王子 | 安托万·德·圣-埃克苏佩里 | 文学 | 已读 | 5 |
| 人类简史 | 尤瓦尔·赫拉利 | 历史 | 想读 | — |
| 局外人 | 阿尔贝·加缪 | 文学 | 已读 | 4 |
| 也许你该找个人聊聊 | 洛莉·戈特利布 | 心理 | 想读 | — |
| 设计中的设计 | 原研哉 | 设计 | 想读 | — |

## 接口

- **OpenAPI 规范**：[docs/openapi.json](docs/openapi.json)（与运行中 `/v3/api-docs` 的一致性由 `OpenApiContractIntegrationTest` 断言）。
- **接口文档**：[docs/API.md](docs/API.md) 由脚本从 `docs/openapi.json` 生成，包含每个接口的方法、路径、鉴权、参数、请求体、响应结构、状态码与 curl 示例；请勿手工编辑。
- **在线文档**：运行后访问 `/v3/api-docs`（JSON）或 `/swagger-ui.html`（UI，仅 `/api/**` 纳入文档，actuator 不纳入）。
- **错误码表**：[docs/errors.md](docs/errors.md)。

修改接口注解或 DTO 后重新生成文档（在仓库根目录执行，需要 Node.js 18+ 与可用的 JDK）：

```powershell
mvn -B -DskipTests package          # 生成 target/book-manager.jar
node scripts/export-openapi.mjs     # 启动临时 JAR（临时 H2 库、演示数据关闭），导出并稳定排序 docs/openapi.json
node scripts/generate-api-docs.mjs  # 从 docs/openapi.json 生成 docs/API.md
```

`export-openapi.mjs` 会自行选择空闲端口、在系统临时目录建临时 H2 文件库并在结束后停止自己启动的进程；不访问外网、不改动仓库内数据目录。可用 `OPENAPI_EXPORT_TIMEOUT_MS` 调整等待超时。

最短上手流程：

```bash
BASE=http://localhost:8080

# 登录演示账号（role=admin）
TOKEN=$(curl -s -X POST "$BASE/api/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"demo1234"}' | jq -r .token)

# 查看已读书架，按评分排序（旧数组响应，不带 page/size）
curl -s -G "$BASE/api/books" \
  -H "Authorization: Bearer $TOKEN" \
  --data-urlencode "status=read" --data-urlencode "sort=rating"

# 分页 + 前缀搜索（带 page/size 即返回分页信封）
curl -s -G "$BASE/api/books" \
  -H "Authorization: Bearer $TOKEN" \
  --data-urlencode "page=1" --data-urlencode "size=20" \
  --data-urlencode "q=小" --data-urlencode "sort=title"

# 撤销当前用户全部令牌
curl -s -X POST "$BASE/api/auth/logout-all" -H "Authorization: Bearer $TOKEN"
```

响应统一为 JSON：字段错误返回 `400` 和字段级说明，未登录或令牌失效返回 `401`，权限不足返回 `403`，访问不存在的资源或他人资源返回 `404`，注册冲突返回 `409`，版本冲突返回 `412`，超过注册/登录请求配额或登录失败限流返回 `429`（带 `Retry-After` 头与 `retryAfter`/`retryAfterSeconds`/`retryAfterUnit` 字段）。

### 分页与兼容行为（前端适配要点）

| 请求 | 响应 |
| --- | --- |
| `GET /api/books`（不带 `page` 也不带 `size`） | 旧行为：`BookView[]` 数组（按 `sort`/`status`/`query` 过滤排序；`q` 也支持但不分页） |
| `GET /api/books?page=1` 或 `?size=10` 或两者 | 分页信封：`{"items":[...],"page":1,"size":20,"total":N,"totalPages":M}`；缺省的 `page` 为 1、缺省的 `size` 为 20 |
| `page<1`、`size<1`、`size>100`、非整数、`sort`/`status` 不在白名单 | `400`，`fields` 指出具体字段（可同时多个） |

- 新增/变更字段：登录与注册响应的 `user` 对象、`GET /api/auth/me` 新增 `role` 字段（`reader`/`admin`），其余既有字段不变；`POST /api/auth/logout-all` 为新增接口。前端无需改动即可继续工作，若要展示角色或管理馆藏再消费 `role`。
- 书架响应新增整数 `version` 字段；`PUT /api/books/{id}` 返回 `ETag: "N"` 并接受可选的 `If-Match: "N"`，版本不匹配返回 `412`。不带 `If-Match` 保持原有最后写入生效的兼容行为；`GET`、`POST`、`DELETE` 不返回或校验 `ETag`，本版本也没有 `PATCH` 端点。并发更新可能覆盖的旧客户端应在 `PUT` 时携带 `If-Match`。
- 每个用户默认最多 1000 条书架记录、5000 条笔记，超限分别返回 `409`（非字段校验错误）；旧 `query` 搜索超长或超过 8 个词返回 `400`。
- 馆藏写操作需要 `admin`；`demo` 在演示数据启用时是 `admin`，普通注册用户调用写操作返回 `403`（错误体为 `ApiError`）。

## 数据库配置（MySQL / MariaDB）

默认的 H2 配置适合本地运行和演示。使用 MySQL 或 MariaDB 时，先创建 `utf8mb4` 数据库和专用账号，再通过 `SPRING_PROFILES_ACTIVE` 选择 `mariadb` 或 `mysql`，连接信息用环境变量提供。两个正式 profile 默认启用证书链与主机名校验的 TLS，需为目标数据库配置可信 CA（例如通过 JVM truststore）：

```sql
CREATE DATABASE IF NOT EXISTS reading_workspace
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'reading_app'@'localhost' IDENTIFIED BY '替换为你的数据库密码';
GRANT ALL PRIVILEGES ON reading_workspace.* TO 'reading_app'@'localhost';
FLUSH PRIVILEGES;
```

```powershell
$env:SPRING_PROFILES_ACTIVE = "mysql"
$env:DB_USERNAME = "reading_app"
$env:DB_PASSWORD = "替换为你的数据库密码"
java -jar target/book-manager.jar
```

- `mysql` 默认使用 `sslMode=VERIFY_IDENTITY`，`mariadb` 默认使用 `sslMode=verify-full`；证书不匹配或数据库不支持 TLS 时连接会失败，不会静默降级。仅本机明文开发环境可显式追加 `mysql-local` 或 `mariadb-local` profile 关闭 TLS（例如 `mysql,mysql-local`），生产禁止启用 local profile。
- 两个 profile 中 `DB_URL` 默认指向 `127.0.0.1:3306/reading_workspace`，`DB_USERNAME` 为 `reading_app`，`DB_PASSWORD` 默认空，只适合本机开发起步；部署必须通过环境变量提供真实凭据，`app.demo-data.enabled` 在所有 profile 中默认 `false`。
- 表结构与升级由 Flyway 迁移管理（`src/main/resources/db/migration`）：新库从 V1 依次执行到 V4；旧库（已有业务表、无 `flyway_schema_history`）以 `baseline-version=1` 建立基线后执行 V2–V4，老用户角色默认 `reader`、`username_lower` 回填、书架 `version` 默认 0，数据保留。`sql/` 下的脚本针对旧控制台的 `library_db.books`，与 REST 服务互不影响；`sql/legacy/schema.sql` 仅为旧 REST 建表脚本留档参考。
- 自动化测试默认使用内存 H2（`MODE=MySQL`）。真实库实测：MariaDB 10.11.10 完成空库/旧库 V4 迁移、打包 JAR 启动；MySQL 8.0.46 完成空库 V4 迁移、24 项冒烟与延迟/并发压测，且同一套用例 93/98 通过（剩余 5 项为用例主动钉住 H2 的配置隔离用例）。范围、数字与命令见 [docs/perf.md](docs/perf.md)，部署到目标数据库前仍应重新执行迁移与冒烟。

## 安全设计

- 密码只保存 BCrypt 哈希；登录失败统一返回“用户名或密码不正确”；不存在的账号也执行一次固定的 BCrypt 比对，降低按响应耗时枚举账号的可能，任何日志都不输出密码、请求体或令牌。
- 登录失败限流按用户名（忽略大小写）+ 客户端 IP 计数，15 分钟内最多 5 次失败，第 6 次起与锁定期内返回 `429`（含 `Retry-After` 头与 `retryAfter`/`retryAfterSeconds` 秒数）；成功登录清除该键。另按客户端 IP 限制注册（默认每小时 10 次）和登录（默认每 15 分钟 60 次，含成功与失败），计数表与登录失败表由定时任务清理过期记录；注册成功后仍对客户端呈现统一结果，用户名冲突统一返回同一条 `409`。
- 令牌为 32 字节 `SecureRandom` 随机值，只在签发时返回一次明文，数据库保存 SHA-256 摘要，7 天过期；登出只删除当前令牌；每用户活跃令牌上限 10（逐出最旧）；登录签发前清理过期令牌，并有每日 03:30 的定时清理兜底；`logout-all` 撤销当前用户全部令牌返回撤销数量，旧令牌立即 401。
- 使用 Bearer 令牌而非 Cookie，安全配置为 `STATELESS` 并关闭 CSRF。
- 角色授权：`/api/catalog` 的 POST/PUT/DELETE 要求 `ROLE_ADMIN`（`demo` 在演示数据启用时为 admin），普通用户 403；其余认证接口只要求已登录。
- 个人书架、阅读进度、笔记的每条 SQL 都带当前用户的 `user_id` 条件；访问他人数据与不存在的数据均返回 `404`。SQL 全部参数化，搜索中的 `%`、`_` 按普通字符匹配；排序字段走白名单映射，不拼接用户输入。书架 `PUT` 支持可选的 `If-Match` 版本校验，防止并发写覆盖；注册与登录请求配额、用户配额均以数据库为准。
- CORS 使用 `APP_CORS_ALLOWED_ORIGINS` 精确来源白名单，默认只包含本地开发来源与 `https://z3126.github.io`，不允许携带凭据；生产必须覆盖为实际前端来源，留空表示不允许任何跨域来源，其他来源返回 `403`。
- 过滤器顺序固定为 `RequestIdFilter`（`HIGHEST_PRECEDENCE`）→ `SecurityHeadersFilter`（+5）→ `ApiCorsFilter`（+10）→ Spring Security 链；客户端 IP 只采信 `TRUSTED_PROXIES` 所列代理传来的 `X-Forwarded-For`，默认不信任任何代理。
- 响应统一设置 `X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Cache-Control: no-store`、`Referrer-Policy: no-referrer`、`Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` 等响应头，不返回 `Server` 头，不向客户端暴露异常堆栈。
- Actuator 暴露策略：仅 `health,info,metrics`；`/actuator/health` 公开且只返回 `{"status":"UP"}`（`show-details: never`、`show-components: never`）；`/actuator/info`、`/actuator/metrics/**` 仅 `ROLE_ADMIN`（匿名 401、reader 403、admin 200）；其余端点未暴露（404）。其他业务端点仍按原规则鉴权。

## 可观测性

- **请求 ID**：接受 `X-Request-Id`（仅 1–64 位字母、数字、点、下划线、连字符），合法则原样沿用，缺失或非法则生成 UUID；响应头回传同一个 ID（含 401/403/404 等错误响应）。非法原始值不会回显到响应，也不会写入日志。日志格式 `%d %-5level [%X{requestId:-}] %logger - %msg`，每请求一行：`requestId=... method=GET path=/api/books status=200 durationMs=...`，只记路径不记查询串与请求头（避免令牌泄漏），请求结束（含异常）在 `finally` 中清理 MDC。
- **健康检查**：`GET /actuator/health`（公开）。
- **指标与信息**：`GET /actuator/info`、`GET /actuator/metrics`、`GET /actuator/metrics/{name}` 仅 admin。
- **错误码表**：[docs/errors.md](docs/errors.md)。

## Docker

### 一键起全栈（MySQL 8 + 应用，推荐本地开发）

```powershell
Copy-Item .env.example .env        # 先改成自己的密码；.env 已被 .gitignore 忽略
docker compose up -d --build       # 构建镜像 + 起 MySQL 与应用
docker compose ps                  # app、mysql 均为 healthy
curl http://127.0.0.1:8090/actuator/health
pwsh -File scripts/smoke.ps1 -Base http://127.0.0.1:8090
docker compose down                # 停止；docker compose down -v 会清空数据卷
```

- MySQL 端口只绑 `127.0.0.1:3307`，容器网络内由应用通过服务名 `mysql` 访问，数据库不对局域网/公网暴露。
- 应用使用 `mysql,mysql-local` 两个 profile：`mysql` 提供驱动与账号，`mysql-local` 仅本机关闭 TLS；部署到真实服务器时请去掉 `mysql-local` 并配置可信 CA。
- `depends_on: mysql: service_healthy` 保证 MySQL 健康后才启动应用，Flyway 在应用启动时完成 V1–V4 迁移。
- 数据持久化在命名卷 `mysql-data`；`docker compose down -v` 才会清空。
- 本机实测（2027-01-02）：`docker compose up -d --build` 构建成功，空库 Flyway V1→V4 用时 5.9 s，24 项冒烟全通过，延迟与并发数据见 [docs/perf.md](docs/perf.md)。

### 手动构建与运行

```powershell
docker build -t java-book-manager:local .

# 默认：H2 文件库持久化到卷 /app/data，演示数据关闭，端口 8080
docker run --rm -p 8080:8080 -v library-data:/app/data java-book-manager:local

# 连接外部 MySQL（数据库负责持久化；需为目标数据库配置可信证书）
docker run --rm -p 8080:8080 `
  -e SPRING_PROFILES_ACTIVE=mysql `
  -e DB_URL="jdbc:mysql://host.docker.internal:3306/reading_workspace?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&sslMode=VERIFY_IDENTITY" `
  -e DB_USERNAME=reading_app -e DB_PASSWORD="***" `
  java-book-manager:local
```

- 多阶段构建：`maven:3.9-eclipse-temurin-17` 构建（先 `dependency:go-offline` 缓存依赖，再 `mvn -B -DskipTests package`），`eclipse-temurin:17-jre-jammy` 运行。
- 运行阶段用系统非 root 账号 `appuser`（uid 1001，`/usr/sbin/nologin`），不使用 root；`/app/data` 为数据卷。
- 容器默认环境变量：`DB_URL` 指向 `/app/data/reading-workspace` 的 H2 文件库、`DB_USERNAME=sa`、`DEMO_DATA_ENABLED=false`（需要演示账号时显式 `-e DEMO_DATA_ENABLED=true`）、`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8`；镜像不设置默认 `DB_PASSWORD`，外部数据库密码必须由部署方注入。
- `HEALTHCHECK` 用镜像内 bash 的 `/dev/tcp` 请求 `http://127.0.0.1:${SERVER_PORT}/actuator/health` 并断言 `"status":"UP"`（不依赖 curl）。
- 应用配置 `server.shutdown=graceful`、`spring.lifecycle.timeout-per-shutdown-phase=${SHUTDOWN_TIMEOUT:30s}`；`ENTRYPOINT` 使用 exec 形式的 `java -jar`，容器收到 SIGTERM 时由 Spring 停止接收新请求并等待在途请求结束，JVM 是 PID 1。该路径已做配置/静态检查，未在真实容器中做停机实测。
- `.dockerignore` 排除 `.git`、`target`、`data`、`logs`、`db.properties*`、文档与脚本等，只把 `pom.xml` 与 `src/` 送入构建阶段，避免本机数据库文件或凭据进入镜像。
- 镜像标签使用主版本滚动标签，正式发布建议固定 digest。
- **验证状态**：多阶段构建、镜像运行、compose 编排、容器内非 root 账号与 healthcheck 均已在本机实测（Docker 引擎 linux/amd64，WSL2 后端，2027-01-02）。`docker compose down` 的优雅停机行为仍未做超时实测。

## 测试与验证

```powershell
mvn test                                      # 全部自动化测试（surefire 已配置 UTF-8 与 Byte Buddy 实验支持）
mvn -B -ntp verify                            # 编译（release 17）、全量测试与打包
mvn -B -ntp spotless:check                    # 格式检查；spotless:apply 可自动修正
mvn -B -ntp org.owasp:dependency-check-maven:check  # 手动 CVE 扫描（不绑定默认构建）
```

Maven Wrapper 固定 Maven 3.9.11，Windows 可用 `.\mvnw.cmd -B -ntp verify`。`maven-enforcer-plugin` 要求 JDK 17–25 与 Maven 3.9+；`surefire` 通过 `-Dnet.bytebuddy.experimental=true` 兼容 JDK 25 上的 Mockito/Byte Buddy。

**最近一次完整执行（2027-01-01）**：`mvn -B -ntp test` 共 **98** 项测试全部通过（Tests run 98、Failures 0、Errors 0、Skipped 0，BUILD SUCCESS）。测试使用内存 H2；`src/test/resources/application-test.yml` 显式启用演示数据，运行配置默认关闭。

**真实 MySQL 8 复跑（2027-01-02）**：把 `spring.datasource` 指向 MySQL 8.0.46 后同一套用例为 **92 通过 / 6 失败**，6 项失败源于用例自身与 H2 强绑定（4 个用例内固定 H2 连接串、`SchemaIntegrationTest` 使用 H2 双引号标识符），不是产品缺陷。原因与复跑命令见 [docs/perf.md](docs/perf.md) 第 7 节。

| 范围 | 测试类 | 数量 | 覆盖内容 |
| --- | --- | --- | --- |
| 账号与安全 | `AuthApiIntegrationTest`、`AuthSecurityIntegrationTest`、`AuthAbuseLimitIntegrationTest`、`CorsConfigIntegrationTest`、`SecurityAndCorsIntegrationTest`、`AuthServiceConstantTimeTest`、`LoginRateLimiterTest`、`QuotaIntegrationTest`、`ClientIpResolverTest` | 34 | 注册/登录/登出、常量时间失败路径、用户名+IP 失败限流、注册与登录 IP 配额、CORS 白名单与暴露头、安全响应头、配额、模拟时钟限流单测、可信代理 IPv4/IPv6 CIDR 解析与非法配置快速失败 |
| 业务 API | `BooksApiIntegrationTest`、`CatalogApiIntegrationTest`、`ShelfPaginationIntegrationTest`、`ReaderApiIntegrationTest`、`EbookControllerBatchProgressTest` | 27 | 书架与馆藏 CRUD、`If-Match`/ETag、分页排序、`q`/`query` 校验、跨用户隔离、批量进度查询形状 |
| 迁移与模式 | `SchemaIntegrationTest` | 3 | V1–V4 空库迁移、旧库 baseline 后 V2–V4 并保留数据、约束/索引/回填、重复启动幂等 |
| 可观测性与契约 | `ObservabilityIntegrationTest`、`OpenApiContractIntegrationTest`、`DemoDataIntegrationTest`、`DemoDataDisabledIntegrationTest` | 10 | 请求 ID、health/metrics 权限、OpenAPI 与真实响应、演示数据默认关闭与显式开启 |
| 旧控制台 | `BookValidatorTest`、`BookDaoImplTest`、`LibraryConsoleTest` | 19 | 旧控制台校验、JDBC CRUD 与菜单流程 |
| 工程约束 | `ProjectHygieneTest` | 5 | 构建/文档/配置一致性等静态检查（真实容器与数据库不在其中） |

### 验证记录

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| JDK 25 + Maven 3.9.11 | 已实测 | 2027-01-01 全量 `mvn test` 98/98 通过；`mvn -B -ntp verify` 与可执行 JAR 打包通过；编译目标为 release 17，未在真实 JDK 17 上运行。 |
| H2 2.3.232（内存 / 文件） | 已实测 | 自动化测试使用内存 H2；打包 JAR 使用临时 H2 文件库完成健康检查与接口冒烟。 |
| MariaDB 10.11.10 | 已实测（迁移与启动） | 真实实例完成空库 Flyway V1→V4；仅含 V1 的旧库 baseline 后成功应用 V2–V4 并保留数据；重新打包的 JAR 在隔离空库启动并成功迁移到 V4；`information_schema` 确认 V4 的 7 个新索引与 4 个新列存在。API 行为、并发冲突与配额由 H2 全量测试覆盖；本轮未在 MariaDB 重跑完整 HTTP 行为冒烟。 |
| MySQL 8（8.0.46） | 已实测 | 2027-01-02：空库 Flyway V1→V4 成功（5.9 s，二次启动 0 迁移）；`information_schema` 确认 V2–V4 的列、CHECK 约束与 5 个二级索引存在；24 项接口冒烟全通过（含 401/403/412/400、ETag、安全头、请求 ID、metrics 权限）。 |
| Docker 构建/运行 | 已实测 | 2027-01-02：`docker compose up -d --build` 多阶段构建成功，app/mysql 均 healthy，容器内非 root 运行，数据库端口仅绑 127.0.0.1。 |
| 性能与并发 | 已实测（同机共压） | 1000 行/用户下 p50 5.6–7.7 ms；8/16/32 并发分别为 1623/2885/2946 QPS（p95 7.4/7.5/19.0 ms，0 错误）；20 万行/用户下搜索 170–184 ms，`EXPLAIN ANALYZE` 定位到 `COUNT(*)` 全行扫描与深 OFFSET 回表。详见 [docs/perf.md](docs/perf.md)。 |
| 数据库 TLS 默认值 | 已做配置检查 | `mysql` 默认 `sslMode=VERIFY_IDENTITY`，`mariadb` 默认 `sslMode=verify-full`；`*-local` profile 显式关闭 TLS。未做真实 CA/证书握手测试。 |
| OWASP dependency-check 11.1.1 | 未在本轮作为门禁执行 | 插件已配置为手动命令；默认 `verify` 不联网扫描，NVD 数据与扫描结果需在可联网环境单独运行确认。 |
| Spotless 2.46.1 | 已实测 | `spotless:check` 检查源码、配置、迁移脚本与文档的 LF 行尾、行尾空白和末尾换行。 |

`ShelfPaginationIntegrationTest` 中对数千条数据的首页耗时只是内存 H2 上的相对基准，不代表生产延迟；生产请以目标数据库的 `EXPLAIN` 与压测为准。
## 旧控制台

原控制台入口为 `com.github.z3126.library.Main`，通过 JDBC 连接 MySQL，运行时需要 `books` 表已存在。编译、启动方式与配置优先级见 [docs/console.md](docs/console.md)。旧控制台的表结构脚本在 `sql/schema.sql` 与 `sql/seed.sql`，与 REST 服务的 Flyway 迁移互不影响。

## 已知范围与限制

- 仅访问令牌，没有刷新令牌、续期、密码找回或邮箱验证；变更见 [CHANGELOG.md](CHANGELOG.md)，架构取舍见 [docs/adr/](docs/adr/)。
- 限流为固定窗口，计数在数据库中共享；过期行依赖定时清理，不会立即删除。极端并发下首次插入计数行可能重试，持续冲突时请求会失败而不是绕过限流。
- 客户端 IP 默认取直连地址；部署在反向代理后必须显式设置 `TRUSTED_PROXIES`，否则所有请求都会被识别为代理地址，导致配额在代理层共享。代理配置错误还可能使来源识别失真。
- `If-Match` 是可选的兼容扩展，不携带时保持原有最后写入生效语义；只有读取 `version`/`ETag` 并在写入时回传的客户端才获得乐观锁保护。空更新不递增版本。
- 每用户书架与笔记配额在写入前检查，未使用同一把锁覆盖“检查+插入”，极端并发下可能短暂超出上限。
- CORS 默认只放行本地开发来源与 `https://z3126.github.io`，生产必须覆盖 `APP_CORS_ALLOWED_ORIGINS`。数据库 profile 默认要求 TLS；`mysql-local`/`mariadb-local` 仅供本机开发，会显式关闭 TLS。
- 馆藏只有 `reader`/`admin` 两种角色，`admin` 只能通过演示数据初始化或直接更新数据库获得。后端只保存电子书元数据与阅读数据，不托管 EPUB 正文。
- ISBN 只校验 10/13 位格式，不校验校验位。`q` 是前缀搜索并利用 `*_lower` 索引；旧 `query` 仍是逐词包含匹配，索引收益有限，并受 40 字符/8 词上限约束。中文排序取拼音首读音，多音字只取第一读音。
- 自动化测试默认使用 H2；真实 MariaDB 10.11.10 已验证空库/旧库 V4 迁移和打包 JAR 启动，MySQL 8.0.46 已验证空库 V4 迁移、24 项冒烟与延迟/并发（见 [docs/perf.md](docs/perf.md)）。同一套 98 项用例在 MySQL 上为 92 通过、6 项因用例固定 H2 连接串或使用 H2 引号语法失败。真实 TLS 数据库握手、公网部署与小时级长稳压测仍未验证。
- Spotless 只启用最小格式规则，未启用全量 Java 重排。
## 作者

- GitHub：[Z3126](https://github.com/Z3126)
- 仓库：[Z3126/java-book-manager](https://github.com/Z3126/java-book-manager)
