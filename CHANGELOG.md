# 更新日志（CHANGELOG）

本文件记录 java-book-manager 后端的真实变更。格式参照 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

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
