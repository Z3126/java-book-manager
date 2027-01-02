# 更新日志（CHANGELOG）

本文件记录 java-book-manager 后端的真实变更。格式参照 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### 新增

- 本地一键起全栈：`docker-compose.yml`（MySQL 8 + 应用，`depends_on: service_healthy`、数据库端口只绑 `127.0.0.1`、命名卷持久化、应用非 root 运行）与 `.env.example`（示例密码，`.env` 已被 `.gitignore` 忽略）。
- `scripts/smoke.ps1`：对运行中的服务做 24 项接口冒烟（健康检查、OpenAPI、401/403/412/400、书架 CRUD 与 ETag、馆藏 admin 权限、安全响应头、`X-Request-Id`、metrics 权限），失败时退出码 1，可直接接进部署后检查。
- `docs/perf.md`：真实 MySQL 8 上的实测记录——空库迁移、24 项冒烟、1000 行与 20 万行两种数据量下的接口延迟、8/16/32 并发吞吐，以及 `EXPLAIN ANALYZE` 定位到的两处线性代价（`COUNT(*)` 全行扫描、深 OFFSET 回表）。

### 验证

- MySQL 8.0.46：空库 Flyway V1→V4 成功（5.9 s），`information_schema` 确认 V2–V4 列/CHECK 约束/索引存在，24 项冒烟全通过。
- Docker：`docker compose up -d --build` 多阶段构建成功，app/mysql 均 healthy；此前记录的「Docker daemon 不可用、未实测」已作废。
- 性能：1000 行/用户 p50 5.6–7.7 ms；8/16/32 并发 1623/2885/2946 QPS（p95 7.4/7.5/19.0 ms，0 错误）；20 万行/用户搜索 170–184 ms。
- 测试跨库：同一套 98 项用例在真实 MySQL 上 93 通过、5 失败；失败 5 项均为用例主动钉住 H2 的配置隔离用例（限流、CORS、演示数据关闭、配额），属测试基座边界，保持原样并记录。
- 测试可移植：`SchemaIntegrationTest` 的 schema 断言改为与数据库无关的取数——历史表版本号按驱动取标识符引号拼装，索引/列存在性改用 JDBC `DatabaseMetaData`（`SchemaProbe`），不再依赖 H2 专有的 `INFORMATION_SCHEMA.INDEXES` 与双引号写法；断言内容未减少。H2 上 98/98 无回归，真实 MySQL 上由 92/98 提升到 93/98。

### 安全与数据一致性

- 登录：用户不存在时执行固定 BCrypt 比对，降低响应耗时枚举；注册冲突返回统一 `409`。新增按客户端 IP 的注册（默认每小时 10 次）与登录（默认每 15 分钟 60 次）固定窗口限流，计数持久化在 `auth_rate_limits`，多实例共享；失败登录表与限流桶均有索引并每日清理过期行。
- 默认配置：演示数据在所有运行 profile 默认关闭，测试配置显式开启；CORS 改为 `APP_CORS_ALLOWED_ORIGINS` 精确白名单并暴露 `ETag`/`Retry-After`/`X-Request-Id`；`TRUSTED_PROXIES` 为空时忽略 `X-Forwarded-For`，仅可信代理传来的转发链接被解析，支持 IPv4/IPv6 精确地址与 CIDR；过滤器顺序显式固定。
- 数据库：Flyway V4 增加 `users.username_lower` 唯一约束、书架小写前缀索引、`reader_books.version` 乐观锁列、登录失败清理索引、笔记列表索引与请求限流表。注册与查询使用小写键；`GET /api/books` 响应新增 `version`，`PUT /api/books/{id}` 支持可选 `If-Match`，冲突返回 `412`，不带时保持兼容。
- 配额与搜索：每用户默认最多 1000 条书架、5000 条笔记；旧 `query` 参数限制 40 字符/8 词。书架批量进度查询改为一次批量读取，避免按电子书逐条查询。
- 部署与工程：数据库 profile 默认启用 TLS 校验证书与主机名，本机明文开发必须显式启用 `mysql-local`/`mariadb-local`；Dockerfile 不再声明默认 `DB_PASSWORD`，使用 exec 形式入口并保留 Spring 优雅停机配置；新增 MIT `LICENSE`、`.editorconfig`、Maven Enforcer（JDK 17–25、Maven 3.9+）与手动 OWASP dependency-check 插件。
- 测试与文档：test 套件扩展到 98 项，覆盖 V4 迁移/约束/索引/乐观锁、限流与配额、常量时间登录、CORS 配置与暴露头、可信代理解析、批量进度查询和静态部署约束；打包 JAR 已在真实 MariaDB 10.11.10 上验证空库/旧库 V4 迁移与启动，API 行为由 H2 套件覆盖。README、OpenAPI、API.md 与错误文档同步。

### 新增

- 后端 CI：`.github/workflows/backend.yml`（push main / pull_request / workflow_dispatch），JDK 17 Temurin、`spotless:check`、`mvn -B -ntp verify`，失败时上传 surefire 报告；已用 actionlint 1.7.12 本地校验。
- 代码格式检查：`spotless-maven-plugin` 2.46.1（LF 行尾、去行尾空白、文件末尾换行），`mvn -B -ntp spotless:check` / `spotless:apply`；不启用 google-java-format，避免全量重排产生大 diff。
- 仓库行尾统一：`.gitattributes`（`* text=auto eol=lf`，`*.cmd`/`*.bat` 为 CRLF）。
- Maven Wrapper：`mvnw` / `mvnw.cmd` + `.mvn/wrapper/maven-wrapper.properties` 固定 Maven 3.9.11（`distributionType=only-script`，不提交 wrapper jar）；本机实测 `mvnw.cmd -v` 与 `mvnw.cmd spotless:check` 成功。
- 文档：本 CHANGELOG 与 `docs/adr/` 架构决策记录（0001 直接 JDBC、0002 H2 默认 + MySQL/MariaDB profile、0003 Flyway 版本化迁移）。

## [1.0.0] - 2026-12-31

后端安全加固、版本化数据库迁移与文档可观测性整改（提交 `4691ca3`）。

### 新增

- **Flyway 版本化迁移**（V1 基线、V2 角色/索引/登录失败表、V3 书名排序键），关闭 `spring.sql.init` 运行时建表；旧 H2 库通过 `baseline-on-migrate` 升级且保留数据；旧 `sql/schema.sql` 仅作迁移历史参考。
- **OpenAPI 3 文档**：springdoc-openapi 2.8.6，`/v3/api-docs` 可读取；`docs/openapi.json` 为提交的规范快照（稳定排序）；`scripts/export-openapi.mjs` 导出、`scripts/generate-api-docs.mjs` 从规范生成 `docs/API.md`。
- **账号安全**：登录失败限流（用户名 + 客户端 IP，15 分钟窗口最多 5 次失败，第 6 次起 429 + `Retry-After` 头 + JSON `retryAfter`/`retryAfterSeconds`）；`TokenService` 每日定时清理 + 登录签发前清理过期令牌，并限制单用户活跃令牌上限 10（逐出最旧）；`POST /api/auth/logout-all` 撤销当前用户全部令牌并返回撤销数量。
- **角色与授权**：`users.role`（`reader`/`admin`，CHECK 约束），注册默认 `reader`，演示初始用户为 `admin`；馆藏写操作（POST/PUT/DELETE `/api/catalog`）仅 `ROLE_ADMIN`；登录与 `/api/auth/me` 返回 `role` 字段（保留原有字段）。
- **分页与排序**：`GET /api/books?page=&size=&q=&status=&sort=recent|title|rating`——真实 SQL 分页/筛选/排序/总数，`size` 上限 100，非法参数返回 400 JSON；排序白名单与中文标题统一排序键；缺省不带 `page`/`size` 仍返回旧数组，兼容现有前端。
- **可观测性**：`spring-boot-starter-actuator` 暴露 `health`/`metrics`/`info`（`health` 公开，`metrics` 仅 admin）；`RequestIdFilter` 接受合法短 `X-Request-Id` 或生成 UUID、响应回传、日志带 requestId/method/path/status/duration 并清理 MDC；`docs/errors.md` 错误码表。
- **Docker**：多阶段 `Dockerfile`（Maven 构建 → JRE 17 运行，非 root，HEALTHCHECK，默认 H2 卷持久化，可切 MySQL profile）与 `.dockerignore`。
- **依赖维护**：`.github/dependabot.yml` 覆盖 maven 与 docker（目录 `/`）。

### 变更

- 演示数据开关 `app.demo-data.enabled` 在 mysql/mariadb profile 下默认关闭，可显式开启；关闭时不创建演示账号，注册流程不受影响。
- `demo-data` 的演示初始用户角色设为 `admin`（仅演示环境）。
- README、`docs/API.md`、`docs/openapi.json` 同步真实响应口径与前端适配说明；环境矩阵记录本机实测版本（JDK 25 + Maven 3.9.11 编译 release 17；CI 为 JDK 17）与 MariaDB 10.11.10 实测结果。

### 测试

- 自动化测试由 52 个增至 78 个（16 个测试类，0 失败 0 跳过），覆盖 Flyway 空库/旧库升级、账号限流与令牌上限/logout-all、角色授权、分页排序筛选、OpenAPI 契约与可观测性。
- 真实启动 JAR：H2 冒烟 63/63；MariaDB 10.11.10 冒烟 63/63（见 `target/smoke*.mjs` 与 README 验证矩阵）。

### 已知限制

- Docker 镜像未在本机构建运行（Docker daemon 不可用），仅静态提供 Dockerfile/.dockerignore 与 `docker build` 命令。
- GitHub Actions 工作流未在远端实际运行（本地已通过 actionlint 校验与等价的 Maven 命令）。
- MySQL 8 未在本机实测；仅 MariaDB 10.11.10 实测。
