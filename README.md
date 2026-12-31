# 图书管理与个人阅读工作台（java-book-manager）

一个基于 Spring Boot 的图书管理与阅读同步后端。项目提供账号认证、个人书架、馆藏图书管理，以及电子书目录、阅读进度和摘录笔记的同步接口；同时保留了早期用 Java 控制台实现的课程设计版本。

本仓库只包含后端代码、SQL 脚本与测试，不包含前端页面和 EPUB 文件。

## 功能

- **账号**：注册、登录、查询当前用户、登出、撤销全部令牌。密码使用 BCrypt 哈希保存；登录签发随机 Bearer 令牌，有效期 7 天，服务端只保存令牌的 SHA-256 摘要。
  - 登录失败限流：按「用户名（忽略大小写）+ 客户端 IP」维度，15 分钟固定窗口内最多 5 次失败；第 6 次及锁定期内返回 `429`，JSON 含 `retryAfter` / `retryAfterSeconds` / `retryAfterUnit`，并带 `Retry-After` 响应头。锁定期内即使密码正确也拒绝，成功登录清除该键。
  - 每个用户最多保留 10 个活跃令牌，超出时逐出最旧的；登录签发前与每日定时任务清理过期令牌。
  - `POST /api/auth/logout-all`（需 Bearer）撤销当前用户全部令牌并返回 `{"revoked": N}`，旧令牌立即 401。
- **角色**：`users.role` 为 `reader` 或 `admin`（数据库 CHECK 约束）。注册默认 `reader`，演示账号 `demo` 初始为 `admin`（仅演示数据初始化时写入）。`/api/catalog` 的写操作（POST/PUT/DELETE）仅 `admin`（`ROLE_ADMIN`）可用，普通用户 403；读操作登录即可。
- **个人书架**：每个用户独立维护书架条目（书名、作者、分类、阅读状态、评分、配色、笔记），支持关键词搜索、状态筛选与排序。
  - 不带 `page`/`size` 时保持旧行为：返回 `BookView` 数组（前端现有用法不受影响）。
  - 带 `page` 或 `size` 任一参数时返回分页信封：`{"items":[...],"page":1,"size":20,"total":123,"totalPages":7}`；`size` 缺省 20、上限 100，`page` 从 1 开始，越界/非数字返回 400 字段错误。
  - `q` 为前缀搜索（书名、作者或拼音排序键以 `q` 开头，配合 B-tree 索引）；旧参数 `query` 保持逐词包含匹配语义。`sort=recent|title|rating`、`status=want|reading|read`。排序与分页均在 SQL 中完成（`COUNT(*)` + `LIMIT/OFFSET`），中文标题按统一的小写拼音排序键 `title_sort` 排序，不依赖数据库 collation。
- **馆藏图书**：书名、作者、分类、ISBN、价格、库存的增删改查。ISBN 会去除空白和连字符后统一格式并保持唯一。馆藏与个人书架是两套独立数据。标题/作者前缀检索走索引。
- **电子书目录**：内置三本公版书的元数据（爱丽丝漫游奇境、傲慢与偏见、福尔摩斯冒险史），匿名可读；登录后返回当前用户自己的阅读进度。目录只含元数据，不含正文。
- **阅读同步**：阅读进度按用户和电子书唯一保存（位置与百分比）；摘录笔记支持增删改查。所有数据按用户隔离。
- **演示数据**：`app.demo-data.enabled=true`（默认 H2）时，首次启动创建演示账号及示例书架、进度和笔记；`mysql`/`mariadb` profile 默认 `false`，`DEMO_DATA_ENABLED=false` 时完全不创建演示数据，新注册用户不受影响。
- **数据库迁移**：Flyway 版本化迁移是唯一运行建表路径（`spring.sql.init.mode=never`），V1 基线、V2 角色/限流表/索引、V3 书架标题排序键；已有旧库通过 `baseline-on-migrate` 建立 V1 基线后执行 V2/V3，数据保留。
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
RequestIdFilter（最高优先级：X-Request-Id 校验/生成、MDC、访问日志）
   │
   ▼
SecurityHeadersFilter ──► ApiCorsFilter ──► Spring Security 过滤器链（TokenAuthenticationFilter）
   │
   ▼
Controller（api/）──► Service（service/）──► JdbcTemplate ──► H2 / MariaDB / MySQL
   │
   ├── 异常与错误路由：ApiExceptionHandler / ApiErrorController ──► 统一 JSON 错误
   └── 启动期：Flyway（db/migration/V1..V3）──► 数据源；TitleSortBackfill 回填历史书架 title_sort
```

- 过滤器位于安全链之前，因此鉴权失败、CORS 拒绝等错误响应同样带有安全响应头与 `X-Request-Id`。
- 业务异常由 `ApiExceptionHandler` 统一转换为 `{"error": "...", "fields": {...}}`，不返回堆栈。
- 错误码表与字段校验口径见 [docs/errors.md](docs/errors.md)。

```text
java-book-manager/
├─ pom.xml
├─ Dockerfile / .dockerignore        多阶段构建（Maven 构建 → JRE 17 非 root 运行，带 healthcheck）
├─ .github/dependabot.yml            Maven（directory "/"）与 Docker 依赖更新
├─ db.properties.example             旧控制台连接配置示例
├─ docs/
│  ├─ API.md                         由 scripts/generate-api-docs.mjs 从 openapi.json 生成（勿手改）
│  ├─ openapi.json                   由 scripts/export-openapi.mjs 从运行中的 /v3/api-docs 导出（稳定排序）
│  ├─ errors.md                      错误码表、字段校验口径、429 契约、可观测性说明
│  └─ console.md                     旧控制台运行说明
├─ scripts/
│  ├─ export-openapi.mjs             启动打包后的 JAR（临时 H2），抓取并规范化 /v3/api-docs
│  └─ generate-api-docs.mjs          从 openapi.json 生成 docs/API.md
├─ sql/
│  ├─ schema.sql / seed.sql          旧控制台 MySQL 脚本（library_db.books）
│  └─ legacy/schema.sql              旧 REST 建表脚本留档（不参与运行，仅兼容引导参考）
├─ src/main/resources/
│  ├─ application.yml                默认 H2 配置、Flyway、限流/令牌/演示数据开关、actuator、springdoc
│  ├─ application-mariadb.yml
│  ├─ application-mysql.yml
│  └─ db/migration/
│     ├─ V1__baseline.sql            六张基础表（原 schema.sql）
│     ├─ V2__roles_indexes_login_attempts.sql  role + CHECK、login_attempts、分页/限流/清理索引
│     └─ V3__reader_books_title_sort.sql       reader_books.title_sort 与排序索引
├─ src/main/java/com/github/z3126/library/
│  ├─ ReadingWorkspaceApplication.java   REST 服务启动类（@Scheduled 启用）
│  ├─ Main.java / LibraryConsole.java    旧控制台入口与菜单
│  ├─ api/          控制器、OpenAPI 注解、统一异常处理与错误结构
│  ├─ config/       安全配置、请求 ID 过滤器、CORS、安全响应头、Jackson、OpenAPI 配置
│  ├─ security/     认证用户、令牌服务（清理/上限/撤销）、登录限流、Bearer 认证过滤器
│  ├─ service/      认证、书架、馆藏、电子书目录、阅读同步、演示数据初始化、标题排序回填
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

- surefire 的 `argLine` 已固定 `-Dfile.encoding=UTF-8 -Djdk.attach.allowAttachSelf=true`，直接 `mvn test` 即可（本机默认 JDK 25 下无需额外参数；测试仍以 release 17 编译）。
- 服务默认监听 `8080` 端口，可用 `curl http://localhost:8080/api/health` 确认启动成功。
- 默认使用 H2 文件数据库 `./data/reading-workspace`（相对启动目录，首次启动自动创建，已在 `.gitignore` 中忽略）。
- 启动时由 Flyway 执行 `classpath:db/migration` 迁移；已存在旧表但没有 `flyway_schema_history` 的旧库会先建立 V1 基线再执行 V2/V3，不清空数据。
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
| `DEMO_DATA_ENABLED` | `true`（`mysql`/`mariadb` profile 为 `false`） | 是否创建演示账号与示例数据（`app.demo-data.enabled`） |
| `TOKEN_MAX_PER_USER` | `10` | 每用户活跃令牌上限，超出逐出最旧（`app.tokens.max-per-user`） |
| `TOKEN_CLEANUP_CRON` | `0 30 3 * * *` | 每日清理过期令牌（Asia/Shanghai，`app.tokens.cleanup-cron`） |
| `LOGIN_LIMIT_WINDOW_SECONDS` | `900` | 登录失败限流窗口秒数（`app.login-limit.window-seconds`） |
| `LOGIN_LIMIT_MAX_FAILURES` | `5` | 窗口内最多失败次数（`app.login-limit.max-failures`） |

也可以用 Spring Boot 的标准方式覆盖，例如 `java -jar target/book-manager.jar --server.port=9090 --app.demo-data.enabled=false`。

> 限流计数保存在数据库表中，进程重启不会丢失；窗口为固定窗口（从该键第一次失败时刻起算 15 分钟），窗口结束后首次尝试会重新计数。客户端 IP 取 `request.getRemoteAddr()`（未信任 `X-Forwarded-For`）；部署在反向代理后时请自行配置 `server.forward-headers-strategy` 并按需调整取值策略。

### 演示账号

`app.demo-data.enabled=true` 时，启动时若数据库中不存在 `demo` 用户，`DemoDataInitializer` 会创建账号 `demo`（密码 `demo1234`，显示名“演示读者”，角色 `admin`），并写入 8 本书架条目以及电子书 `alice` 的一条示例进度和一条示例笔记。`demo` 已存在时整体跳过，不覆盖已有数据；新注册用户的书架、进度和笔记均为空，角色为 `reader`。

> `demo` / `demo1234` 是公开的演示账号，密码很弱，仅用于本地体验接口，不要用于存放真实数据。正式部署请设置 `DEMO_DATA_ENABLED=false`（`mysql`/`mariadb` profile 默认即关闭；`Dockerfile` 中也默认关闭）。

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

响应统一为 JSON，字段错误时返回 `400` 和字段级说明，未登录或令牌失效返回 `401`，权限不足返回 `403`，访问不存在的资源或他人资源返回 `404`，登录限流触发返回 `429`（带 `Retry-After` 头与 `retryAfter`/`retryAfterSeconds`/`retryAfterUnit` 字段）。

### 分页与兼容行为（前端适配要点）

| 请求 | 响应 |
| --- | --- |
| `GET /api/books`（不带 `page` 也不带 `size`） | 旧行为：`BookView[]` 数组（按 `sort`/`status`/`query` 过滤排序；`q` 也支持但不分页） |
| `GET /api/books?page=1` 或 `?size=10` 或两者 | 分页信封：`{"items":[...],"page":1,"size":20,"total":N,"totalPages":M}`；缺省的 `page` 为 1、缺省的 `size` 为 20 |
| `page<1`、`size<1`、`size>100`、非整数、`sort`/`status` 不在白名单 | `400`，`fields` 指出具体字段（可同时多个） |

- 新增/变更字段：登录与注册响应的 `user` 对象、`GET /api/auth/me` 新增 `role` 字段（`reader`/`admin`），其余既有字段不变；`POST /api/auth/logout-all` 为新增接口。前端无需改动即可继续工作，若要展示角色或管理馆藏再消费 `role`。
- 馆藏写操作需要 `admin`；`demo` 在演示数据启用时是 `admin`，普通注册用户调用写操作返回 `403`（错误体为 `ApiError`）。

## 数据库配置（MySQL / MariaDB）

默认的 H2 配置适合本地运行和演示。使用 MySQL 或 MariaDB 时，先创建 `utf8mb4` 数据库和专用账号，再通过 `SPRING_PROFILES_ACTIVE` 选择 `mariadb` 或 `mysql`，连接信息用环境变量提供：

```sql
CREATE DATABASE IF NOT EXISTS reading_workspace
  CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'reading_app'@'localhost' IDENTIFIED BY '替换为你的数据库密码';
GRANT ALL PRIVILEGES ON reading_workspace.* TO 'reading_app'@'localhost';
FLUSH PRIVILEGES;
```

```powershell
$env:SPRING_PROFILES_ACTIVE = "mysql"
$env:DB_URL = "jdbc:mysql://127.0.0.1:3306/reading_workspace?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai"
$env:DB_USERNAME = "reading_app"
$env:DB_PASSWORD = "替换为你的数据库密码"
java -jar target/book-manager.jar
```

- 两个 profile 中 `DB_URL` 默认指向 `127.0.0.1:3306/reading_workspace`，`DB_USERNAME` 为 `reading_app`，`DB_PASSWORD` 为空，只适合本机开发起步；`app.demo-data.enabled` 在两个 profile 中默认 `false`。
- `mysql` profile 默认连接串带有 `useSSL=false`，生产环境应启用 TLS 并去掉该参数。
- 表结构与升级由 Flyway 迁移管理（`src/main/resources/db/migration`）：新库从 V1 依次执行到 V3；旧库（已有业务表、无 `flyway_schema_history`）以 `baseline-version=1` 建立基线后只执行 V2/V3，老用户角色默认 `reader`，数据保留。`sql/` 下的脚本针对旧控制台的 `library_db.books`，与 REST 服务互不影响；`sql/legacy/schema.sql` 仅为旧 REST 建表脚本留档参考。
- 本仓库自动化测试全部基于内存 H2（`MODE=MySQL`）；`mysql`/`mariadb` profile 的真实数据库验证状态见下方「环境与验证矩阵」，部署前请在目标数据库版本上重新跑一遍迁移与冒烟。

## 安全设计

- 密码只保存 BCrypt 哈希；登录失败统一返回“用户名或密码不正确”，不区分账号是否存在；任何日志都不输出密码或请求体。
- 登录失败限流按用户名（忽略大小写）+ 客户端 IP 计数，15 分钟内最多 5 次失败，第 6 次起与锁定期内返回 `429`（含 `Retry-After` 头与 `retryAfter`/`retryAfterSeconds` 秒数）；成功登录清除该键；不同用户名或 IP 互不影响。
- 令牌为 32 字节 `SecureRandom` 随机值，只在签发时返回一次明文，数据库保存 SHA-256 摘要，7 天过期；登出只删除当前令牌；每用户活跃令牌上限 10（逐出最旧）；登录签发前清理过期令牌，并有每日 03:30 的定时清理兜底；`logout-all` 撤销当前用户全部令牌返回撤销数量，旧令牌立即 401。
- 使用 Bearer 令牌而非 Cookie，安全配置为 `STATELESS` 并关闭 CSRF。
- 角色授权：`/api/catalog` 的 POST/PUT/DELETE 要求 `ROLE_ADMIN`（`demo` 在演示数据启用时为 admin），普通用户 403；其余认证接口只要求已登录。
- 个人书架、阅读进度、笔记的每条 SQL 都带当前用户的 `user_id` 条件；访问他人数据与不存在的数据均返回 `404`。SQL 全部参数化，搜索中的 `%`、`_` 按普通字符匹配；排序字段走白名单映射，不拼接用户输入。
- CORS 仅允许 `http://localhost:<任意端口>`、`http://127.0.0.1:<任意端口>` 和 `https://z3126.github.io`，不允许携带凭据；其他来源的跨域请求返回 `403`。
- 响应统一设置 `X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Cache-Control: no-store`、`Referrer-Policy: no-referrer`、`Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` 等响应头，不返回 `Server` 头，不向客户端暴露异常堆栈。
- Actuator 暴露策略：仅 `health,info,metrics`；`/actuator/health` 公开且只返回 `{"status":"UP"}`（`show-details: never`、`show-components: never`）；`/actuator/info`、`/actuator/metrics/**` 仅 `ROLE_ADMIN`（匿名 401、reader 403、admin 200）；其余端点未暴露（404）。其他业务端点仍按原规则鉴权。

## 可观测性

- **请求 ID**：接受 `X-Request-Id`（仅 1–64 位字母、数字、点、下划线、连字符），合法则原样沿用，缺失或非法则生成 UUID；响应头回传同一个 ID（含 401/403/404 等错误响应）。非法原始值不会回显到响应，也不会写入日志。日志格式 `%d %-5level [%X{requestId:-}] %logger - %msg`，每请求一行：`requestId=... method=GET path=/api/books status=200 durationMs=...`，只记路径不记查询串与请求头（避免令牌泄漏），请求结束（含异常）在 `finally` 中清理 MDC。
- **健康检查**：`GET /actuator/health`（公开）。
- **指标与信息**：`GET /actuator/info`、`GET /actuator/metrics`、`GET /actuator/metrics/{name}` 仅 admin。
- **错误码表**：[docs/errors.md](docs/errors.md)。

## Docker

```powershell
docker build -t java-book-manager:local .

# 默认：H2 文件库持久化到卷 /app/data，演示数据关闭，端口 8080
docker run --rm -p 8080:8080 -v library-data:/app/data java-book-manager:local

# 连接外部 MySQL（数据持久化由数据库负责，无需挂载卷）
docker run --rm -p 8080:8080 `
  -e SPRING_PROFILES_ACTIVE=mysql `
  -e DB_URL="jdbc:mysql://host.docker.internal:3306/reading_workspace?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false" `
  -e DB_USERNAME=reading_app -e DB_PASSWORD="***" `
  java-book-manager:local
```

- 多阶段构建：`maven:3.9-eclipse-temurin-17` 构建（先 `dependency:go-offline` 缓存依赖，再 `mvn -B -DskipTests package`），`eclipse-temurin:17-jre-jammy` 运行。
- 运行阶段用系统非 root 账号 `appuser`（uid 1001，`/usr/sbin/nologin`），不使用 root；`/app/data` 为数据卷。
- 容器默认环境变量：`DB_URL` 指向 `/app/data/reading-workspace` 的 H2 文件库、`DEMO_DATA_ENABLED=false`（安全默认，需要演示账号时显式 `-e DEMO_DATA_ENABLED=true`）、`JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75.0 -Dfile.encoding=UTF-8`。
- `HEALTHCHECK` 用镜像内 bash 的 `/dev/tcp` 请求 `http://127.0.0.1:${SERVER_PORT}/actuator/health` 并断言 `"status":"UP"`（不依赖 curl）。
- `.dockerignore` 排除 `.git`、`target`、`data`、`logs`、`db.properties*`、文档与脚本等，只把 `pom.xml` 与 `src/` 送入构建阶段，避免本机数据库文件或凭据进入镜像。
- 镜像标签使用主版本滚动标签，正式发布建议固定 digest。
- **验证状态**：本开发机存在 Docker CLI 但 daemon 不可用，`docker build` 未在本机实测（详见「环境与验证矩阵」）；Dockerfile 为静态编写与检查，首次在有 daemon 的环境构建时请查看构建日志。

## 测试与验证

```powershell
mvn -B test                                        # 全部自动化测试（surefire argLine 已含 -Djdk.attach.allowAttachSelf=true）
mvn -B -DskipTests package                         # 构建可执行 JAR：target/book-manager.jar
mvn -B test -Djdk.attach.allowAttachSelf=true      # 等价写法（命令行参数覆盖同名 argLine，结果一致）
mvn -B -ntp spotless:check                         # 格式检查：LF 行尾 / 行尾空白 / 文件末尾换行（CI 同命令）
mvn -B -ntp spotless:apply                         # 自动应用同样的格式规则
mvn -B -ntp verify                                 # 编译(--release 17) + 全量测试 + 打包（CI 同命令）

# 可选：Maven Wrapper（.mvn/wrapper 固定 Maven 3.9.11，无需本机预装 Maven）
.\mvnw.cmd -B -ntp verify                          # Windows
./mvnw -B -ntp verify                              # Linux / macOS
```

CI：`.github/workflows/backend.yml` 在 push main / pull_request / 手动触发时，用 JDK 17 Temurin 依次执行 `spotless:check` 与 `mvn -B -ntp verify`，失败时上传 surefire 报告。工作流 YAML 已在本地用 actionlint 1.7.12 校验，但尚未在 GitHub 远端实际运行。

**最近一次完整执行（2026-12-31）**：`mvn -B test -Djdk.attach.allowAttachSelf=true` 共 **78** 项测试全部通过：Tests run 78、Failures 0、Errors 0、Skipped 0，BUILD SUCCESS。测试使用内存 H2 数据库，不依赖外部数据库，也不会读写默认的 H2 文件数据。

| 测试类 | 数量 | 覆盖内容 |
| --- | --- | --- |
| `AuthApiIntegrationTest` | 7 | 注册与 BCrypt 落库、参数校验与未知字段拒绝、登录失败信息统一、登出只撤销当前令牌、过期令牌处理 |
| `AuthSecurityIntegrationTest` | 5 | 登录失败限流第 6 次 429 + Retry-After/JSON 字段、锁定期内正确密码也拒绝、窗口过期重置、用户名/IP 隔离、清除限流键；50 次连续登录令牌行数有界且最新令牌有效、逐出最旧、登出全部 |
| `BooksApiIntegrationTest` | 6 | 书架增删改查、评分规则、部分更新、跨用户隔离、搜索与排序 |
| `CatalogApiIntegrationTest` | 7 | 馆藏增删改查（admin 调用）、ISBN 规范化与重复冲突、价格库存校验、与书架数据独立、reader 写操作 403 |
| `DemoDataDisabledIntegrationTest` | 1 | `app.demo-data.enabled=false` 不创建演示账号与数据、新注册不受影响 |
| `DemoDataIntegrationTest` | 2 | 演示数据内容（含 demo 为 admin）、初始化幂等、新用户数据为空 |
| `ObservabilityIntegrationTest` | 4 | X-Request-Id 回显/生成/非法清洗、401/404 带请求 ID、MDC 设置与正常/异常清理、请求日志字段与不记查询串、actuator health 公开且 info/metrics 仅 admin、未暴露端点 404 |
| `OpenApiContractIntegrationTest` | 3 | 提交的 openapi.json 与运行中 `/v3/api-docs` 规范化后一致且格式稳定、关键请求/响应/错误结构与 429 契约、真实响应字段与 spec 一致 |
| `ReaderApiIntegrationTest` | 7 | 电子书目录与匿名访问、进度 upsert、笔记增删改查、跨用户隔离 |
| `SchemaIntegrationTest` | 3 | Flyway 迁移后表与约束完整（V1→V3 + 迁移历史成功）、旧库 baseline→V2/V3 数据保留、重复启动幂等 |
| `SecurityAndCorsIntegrationTest` | 5 | 公开与受保护端点、错误 JSON 结构、安全响应头、CORS 允许与拒绝场景 |
| `ShelfPaginationIntegrationTest` | 5 | 分页信封与总数、页码/大小边界与 400、状态与关键词筛选、三种排序在 SQL 层生效、旧数组与分页兼容、注入式 sort 被拒、中文标题拼音排序、数千行批量数据首页耗时参考 |
| `BookValidatorTest` | 9 | 字段整理、ISBN 格式、价格与库存校验（旧控制台） |
| `BookDaoImplTest` | 7 | 增删改查、可空 ISBN、唯一约束、通配符转义（旧控制台） |
| `LibraryConsoleTest` | 3 | 菜单流程、非法输入、修改与删除确认（旧控制台） |
| `LoginRateLimiterTest` | 4 | 限流器单元测试（可注入时钟：窗口、第 6 次、成功清除、键隔离） |

REST 集成/契约测试 55 项，旧控制台 19 项，单元测试 4 项，合计 78 项。

### 环境与验证矩阵

| 项目 | 状态 | 说明 |
| --- | --- | --- |
| 本机 JDK 25.0.3（Oracle） | 已实测 | 2026-12-31 全量 `mvn test` 78/78 通过；`mvn package` 通过 |
| 编译目标 release 17 | 已固定 | `maven-compiler-plugin` `<release>17</release>`；**本机未安装 JDK 17，未在真实 JDK 17 上运行测试**；Dockerfile 运行阶段为 JRE 17 镜像（未在本机构建） |
| Maven 3.9.11 | 已实测 | 本机使用工作区内置 Maven 3.9.11 |
| Maven Wrapper（固定 3.9.11） | 已实测 | `mvnw.cmd -B -ntp -v` 输出 Apache Maven 3.9.11；`mvnw.cmd -B -ntp spotless:check` BUILD SUCCESS（首次运行会下载 Maven 发行包） |
| H2 2.3.232（内存，MODE=MySQL） | 已实测 | 78 项自动化测试全部运行在内存 H2 上 |
| H2 文件库 | 已实测 | JAR 冒烟使用仓库内临时 H2 文件库 |
| MariaDB 10.11.10（本机真实实例，`mariadb` profile） | 已实测（2026-12-31 打包 JAR 冒烟） | 空库启动 Flyway V1→V3 成功（`flyway_schema_history` 3 行均为 success=1，`users.role` 默认 `reader`）；同一 JAR 对真实 MariaDB 跑通 63 项 HTTP 冒烟（注册/登录/role、馆藏 reader 403→admin 成功、分页、429、logout-all、`/v3/api-docs`）；不设 `DEMO_DATA_ENABLED` 时 `demo` 登录 401、`users` 仅含新注册用户且书架/笔记为空，确认 profile 默认关闭演示数据；自动化测试套件本身仍只跑在 H2 上 |
| MySQL 8（`mysql` profile / Connector/J 9.5.0） | 未实测 | 仅做了配置静态检查与 H2（MODE=MySQL）兼容运行；部署到 MySQL 8 前请按同一流程跑迁移与冒烟 |
| Docker 构建与运行 | 未实测 | 本机 Docker CLI 存在但 daemon 不可用（`docker info` 失败），无法执行 `docker build`/`docker run`；H2 卷持久化与 healthcheck 逻辑为静态审查 |
| Dependabot | 已提交配置 | `.github/dependabot.yml` 覆盖 maven 与 docker，directory 均为 `/`；托管平台端生效需仓库推送后由平台读取 |
| Spotless 2.46.1（`spotless:check`） | 已实测 | 本机 JDK 25 + Maven 3.9.11 执行 `mvn -B -ntp spotless:check` → BUILD SUCCESS，75 个文件全部 clean（LF 行尾、无行尾空白、末尾换行） |
| GitHub Actions 工作流 | 本地已校验、远端未运行 | actionlint 1.7.12 对 `.github/workflows/backend.yml` 返回 0；CI 中的 JDK 17 运行需推送后由平台执行 |

> 说明：`ShelfPaginationIntegrationTest` 中对数千条数据的首页耗时只是内存 H2 上的相对基准，用于发现退化趋势，不代表生产延迟。MySQL/MariaDB 上的实际耗时取决于索引选择性、表大小与硬件，请以目标环境 `EXPLAIN` 与压测为准。

## 旧控制台

原控制台入口为 `com.github.z3126.library.Main`，通过 JDBC 连接 MySQL，运行时需要 `books` 表已存在。编译、启动方式与配置优先级见 [docs/console.md](docs/console.md)。旧控制台的表结构脚本在 `sql/schema.sql` 与 `sql/seed.sql`，与 REST 服务的 Flyway 迁移互不影响。

## 已知范围与限制

- 只有访问令牌，没有刷新令牌、续期、密码找回、邮箱验证；登录限流为固定窗口（非滑动窗口），计数存于数据库表 `login_attempts`，依靠过期懒清理与每日清理（不会无限增长，但不会在窗口结束时立即删除旧行）；未做多实例部署下的分布式原子计数优化（以数据库行更新实现，单库多实例可共享计数）。
- 馆藏只有 `reader`/`admin` 两种角色，`admin` 只能通过演示数据初始化或直接更新数据库获得，没有提供后台创建管理员的接口。
- 后端只保存电子书元数据和用户的阅读数据，不存储、不解析也不托管 EPUB 正文；前端页面与静态资源不在本仓库内，`/api/ebooks` 返回的 `file` 字段只是约定路径。
- ISBN 只校验格式（10 位或 13 位），不校验校验位。
- 标题/作者前缀搜索依赖 B-tree 索引与前缀匹配（`LIKE 'q%'`）；`query` 旧参数仍是逐词包含匹配（`LIKE '%词%'`）并保持可索引性有限的旧语义；中文排序使用拼音首读音（多音字只取第一读音）。
- 默认的 H2 文件数据库与公开演示账号仅适合本地演示；`mariadb` profile 已在本机 MariaDB 10.11.10 上用打包 JAR 冒烟验证，但自动化测试套件仍只跑 H2；`mysql` profile（MySQL 8 驱动）与 Docker 镜像构建尚未实测（本机 Docker daemon 不可用）。
- CORS 来源为硬编码白名单，部署到其他域名时需修改 `ApiCorsFilter`。
- `Dockerfile` 基础镜像标签为滚动主版本标签，未固定 digest；Docker healthcheck 依赖镜像内 bash（`eclipse-temurin:17-jre-jammy` 提供）。
- Spotless（2.46.1）仅启用轻量格式规则（LF 行尾、去行尾空白、文件末尾换行），未启用 google-java-format 等全量重排；未改动旧控制台代码，仅保留其原有测试。
- 项目变更记录见 [CHANGELOG.md](CHANGELOG.md)；架构决策记录见 [docs/adr/](docs/adr/)（直接 JDBC、H2 默认 + MySQL/MariaDB profile、Flyway 版本化迁移）。

## 作者

- GitHub：[Z3126](https://github.com/Z3126)
- 仓库：[Z3126/java-book-manager](https://github.com/Z3126/java-book-manager)
