# 性能与数据库实测记录

本文件记录 `java-book-manager` 在**真实 MySQL 8** 上的迁移、接口冒烟、延迟与并发压测结果，并给出可复现命令。所有数字均来自本机实测，不是估算。

## 0. 结论摘要

| 结论 | 数据 |
| --- | --- |
| 空库迁移 | MySQL 8.0.46 上 Flyway V1→V4 成功，5.9 s；二次启动 0 迁移 |
| 接口正确性 | 24 项冒烟全通过（含 401/403/412/400、ETag、安全头、请求 ID、metrics 权限） |
| 配额上限（1000 行/用户）下延迟 | p50 5.6–7.7 ms，p95 ≤ 8.9 ms |
| 并发吞吐 | 8 并发 1623 QPS（p95 7.4 ms）；16 并发 2885 QPS（p95 7.5 ms）；32 并发 2946 QPS（p95 19.0 ms），0 错误 |
| 超配额 200 倍（20 万行/用户） | 首页 23.9 ms；含 `q`/`query` 搜索 170–184 ms；深分页（OFFSET 99980）138 ms |
| 延迟来源 | 分页信封里的 `COUNT(*)` 与深 OFFSET 回表；页面数据本身的 SQL 只需 0.6 ms |
| 自动化测试在 MySQL 上 | 98 项中 93 项通过；剩余 5 项为用例主动钉住 H2 的配置隔离用例（schema 断言已改为跨库写法） |

一句话：**在产品配额（1000 条/用户）内，瓶颈不是 SQL 而是 HTTP 与序列化；把数据放大 200 倍才会看到 `COUNT(*)` 与深 OFFSET 的线性代价。**

## 1. 环境

| 项 | 值 |
| --- | --- |
| 机器 | Windows 11 本机，AMD Ryzen 7 7735H（8 核 16 线程），15.2 GB 内存 |
| JDK | 25.0.3（项目以 `--release 17` 编译，`maven-enforcer` 允许 17–25） |
| 应用 | Spring Boot 3.4.4，`java -Xmx512m`，Tomcat 默认线程池，HikariCP `maximum-pool-size=10` |
| 数据库 | MySQL 8.0.46（官方镜像，WSL2 后端容器），`utf8mb4` / `utf8mb4_unicode_ci`，默认 `innodb_buffer_pool_size=128 MB` |
| 部署形态 | `docker compose`：`mysql` + `app` 两个容器，app 以 `mysql,mysql-local` profile 连接真实库 |
| 压测客户端 | 与 app、MySQL **同机**（Python 标准库 `http.client`，多线程 + 长连接） |

> 同机压测意味着客户端、应用、数据库共用同一颗 CPU，数字仅用于同机横向对比与回归，不代表生产容量。生产请用独立压测机并配合真实数据分布。

## 2. 数据库迁移与结构验证（MySQL 8.0.46）

空库启动应用，Flyway 从零执行：

```text
Current version of schema `reading_workspace`: << Empty Schema >>
Migrating schema `reading_workspace` to version "1 - baseline"
Migrating schema `reading_workspace` to version "2 - roles indexes login attempts"
Migrating schema `reading_workspace` to version "3 - reader books title sort"
Migrating schema `reading_workspace` to version "4 - indexes version uniqueness quotas"
Successfully applied 4 migrations to schema `reading_workspace`, now at version v4 (execution time 00:05.936s)
```

结构核对（`information_schema`）：

- 9 张表（含 `flyway_schema_history`），4 个外键；
- V2–V4 新增列存在：`users.role`、`users.username_lower`、`reader_books.title_sort`、`reader_books.title_lower`、`reader_books.author_lower`、`reader_books.version`；
- `CHECK` 约束 `chk_users_role` 生效（`role in ('reader','admin')`）；
- `reader_books` 5 个二级索引：`(user_id, added_at, id)`、`(user_id, status)`、`(user_id, title_sort, added_at, id)`、`(user_id, title_lower)`、`(user_id, author_lower)`。

## 3. 接口冒烟（24 项）

用仓库内脚本对运行中的服务逐项验证，覆盖：健康检查、OpenAPI、匿名 401、登录/当前用户、书架数组与分页信封、拼音前缀搜索、书架增删改、`ETag` 与 `If-Match` 冲突 412、馆藏增删（admin）、普通用户写馆藏 403、电子书匿名读、注册、`logout-all`、`X-Request-Id` 回显、安全响应头、`metrics` 权限、非法分页参数 400。

```powershell
pwsh -File scripts/smoke.ps1 -Base http://127.0.0.1:8090
# PASS=24 FAIL=0
```

## 4. 延迟：1000 行/用户（等于产品配额上限）

每用户配额 `MAX_BOOKS_PER_USER=1000`，因此这是真实上限场景。单连接预热 3 次后连续 20 次，单位毫秒。

| 场景 | p50 | p95 | 说明 |
| --- | --- | --- | --- |
| `page=1&size=20` | 6.98 | 7.65 | 首页分页 |
| `query=sample`（旧参数，包含匹配） | 7.67 | 8.89 | 4 列 `LIKE '%...%'` |
| `q=bucket3`（前缀搜索） | 6.59 | 7.15 | 走 `(user_id, title_lower)` 等索引 |
| `page=50&size=20`（OFFSET 980） | 5.90 | 6.72 | 末页 |
| `q=bucket3&status=read` | 5.61 | 6.05 | 前缀 + 状态过滤 |

结论：1000 行量级下五种查询的差异在 2 ms 以内，`p50` 由 HTTP 与 Jackson 序列化主导，SQL 不是瓶颈。

## 5. 延迟：20 万行/用户（超配额 200 倍）

把同一用户的书架放大到 200 008 行（`reader_books` 单用户），复测同一批接口：

| 场景 | p50 | p95 |
| --- | --- | --- |
| `page=1&size=20` | 23.90 | 24.62 |
| `query=sample` | 183.57 | 208.89 |
| `q=bucket3` | 180.80 | 208.11 |
| `page=5000&size=20`（OFFSET 99980） | 138.43 | 154.22 |
| `q=bucket3&status=read` | 169.73 | 210.15 |

`EXPLAIN ANALYZE`（真实语句，节选）：

```text
-- 首页 COUNT：走覆盖索引，2 万次以内可接受
-> Aggregate: count(0)  (actual time=27.2..27.2 rows=1)
    -> Covering index lookup on reader_books using idx_reader_books_user_status (user_id=1)
       (actual time=0.118..22.1 rows=200008)

-- 旧 query 包含匹配 COUNT：索引回表 20 万行 + 4 列 LIKE 过滤
-> Aggregate: count(0)  (actual time=189..189 rows=1)
    -> Filter: (title_lower like '%sample%' or author_lower like '%sample%' or
                lower(category) like '%sample%' or lower(note) like '%sample%')
    -> Index lookup on reader_books using idx_reader_books_user_added (user_id=1)
       (actual time=0.063..159 rows=200008)

-- q 前缀 COUNT（三列 OR）：优化器未使用前缀索引，仍是 20 万行回表 + 过滤
-> Aggregate: count(0)  (actual time=175..175 rows=1)
    -> Filter: (title_lower like 'bucket3%' or author_lower like 'bucket3%' or title_sort like 'bucket3%')
    -> Index lookup on reader_books using idx_reader_books_user_added (user_id=1)
       (actual time=0.0587..148 rows=200008)

-- 对照：单列前缀 COUNT 走覆盖索引范围扫描（同一批数据只花 6 ms）
-> Aggregate: count(0)  (actual time=6.04..6.04 rows=1)
    -> Covering index range scan on reader_books using idx_reader_books_user_title_lower (user_id=1 ...)
       (actual time=0.0309..3.55 rows=20000)

-- 深分页：OFFSET 99980 需要取 10 万行再丢弃，且真实列要回表
-> Limit/Offset: 20/99980 row(s)  (actual time=107..107 rows=20)
    -> Index lookup on reader_books using idx_reader_books_user_added (user_id=1) (reverse)
       (actual time=0.0785..104 rows=100000)
```

### 5.1 已定位但**未采纳**的优化

在三列 `OR` 前缀匹配上，MySQL 不会用单列前缀索引；强行加覆盖索引 `(user_id, title_lower, author_lower, title_sort)` 并用 `FORCE INDEX` 后，同一 `COUNT(*)` 从 **220 ms 降到 66.7 ms（3.3 倍）**。

未采纳的理由：

1. 该收益只出现在 **单用户超过 10 万行** 时；产品配额是 1000 行，配额内收益为 0。
2. 需要 `FORCE INDEX` 提示固化执行计划，会让优化器失去调整空间，收益与风险不成比例。
3. 真要做大库，正确做法是**改接口语义**（分页不再返回精确 `total`、或加 keyset 分页 `WHERE (added_at, id) < (...)`），而不是加索引提示。

结论已写入本文档，作为容量规划依据；代码保持现状。

## 6. 并发压测

同一批 1000 行数据，请求 `GET /api/books?page=1&size=20&q=bucket3`（含前缀搜索与 `COUNT`）。

| 并发 | 时长 | 成功请求 | QPS | p50 | p95 | p99 | 错误 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 8 线程 | 20 s | 32 468 | 1623.2 | 4.58 | 7.43 | 9.09 | 0 |
| 16 线程 | 15 s | 43 286 | 2884.7 | 5.33 | 7.49 | 8.86 | 0 |
| 32 线程 | 10 s | 29 498 | 2946.4 | 10.07 | 18.98 | 24.42 | 0 |

- 8→16 线程 QPS 近似线性上升，16→32 线程吞吐持平、延迟翻倍，说明本机在 **约 2900 QPS** 处饱和（应用、MySQL、压测客户端共 8 核）。
- 全程 0 个 5xx/4xx 错误，`HikariPool`（10 连接）未出现获取超时。
- 该数字是**单机共压**结果：应用与数据库抢同一颗 CPU，真实生产容量需独立压测机复测。

## 7. 自动化测试在真实 MySQL 上的表现

把 `spring.datasource` 指向真实 MySQL 8.0.46 后执行 `mvn test`：

```powershell
$env:SPRING_DATASOURCE_URL = "jdbc:mysql://127.0.0.1:3307/reading_workspace_test?sslMode=DISABLED&serverTimezone=Asia/Shanghai"
$env:SPRING_DATASOURCE_USERNAME = "reading_app"
$env:SPRING_DATASOURCE_PASSWORD = "***"
$env:SPRING_DATASOURCE_DRIVER_CLASS_NAME = "com.mysql.cj.jdbc.Driver"
.\mvnw.cmd -B -ntp test
```

结果：**Tests run: 98, Failures: 0, Errors: 5** —— 93 项在真实 MySQL 上通过。

| 用例 | 原因 | 处理 |
| --- | --- | --- |
| `AuthAbuseLimitIntegrationTest`（1 项） | 用例内把 `spring.datasource.url` 固定为 H2 内存库，同时又继承了 MySQL 驱动类，上下文加载失败 | 保持原样：该用例要验证的正是“限流配置独立生效”，数据源必须由用例自己钉住 |
| `CorsConfigIntegrationTest`（2 项） | 同上（用例内固定 H2 连接串） | 同上（验证 CORS 从配置读取） |
| `DemoDataDisabledIntegrationTest`（1 项） | 同上 | 同上（验证演示数据默认关闭） |
| `QuotaIntegrationTest`（1 项） | 同上 | 同上（验证配额上限） |

这 5 项不是产品缺陷，而是**故意的隔离**：它们验证的是“某套配置生效时系统行为如何”，配置必须由用例自己指定，改成外部注入反而会让被验证的前提落空。换库复跑时它们不适用，属于测试基座边界，保持原样。

### 已修掉的那 1 项（92 → 93）

`SchemaIntegrationTest` 的第 3 个用例原来查的是 `SELECT "version" FROM "flyway_schema_history"`：双引号在 H2 里是标识符引号，在 MySQL 里是字符串字面量，还用了 H2 专有的 `INFORMATION_SCHEMA.INDEXES` 视图（MySQL 叫 `STATISTICS`）。现已改成与数据库无关的写法，断言内容一字未减：

| 取数需求 | 原写法 | 现写法 |
| --- | --- | --- |
| 历史表版本号 | H2 双引号标识符 | 按驱动取引号（`DatabaseMetaData.getIdentifierQuoteString()`）拼装 |
| 索引是否存在 | `INFORMATION_SCHEMA.INDEXES`（H2 专有） | `DatabaseMetaData.getIndexInfo()` |
| 列是否存在 | `INFORMATION_SCHEMA.COLUMNS` + `LOWER()` | `DatabaseMetaData.getColumns()` |

封装在 `src/test/java/com/github/z3126/library/support/SchemaProbe.java`。**之后新增 schema 断言直接用它的 `hasIndex` / `hasColumn`，不用再关心底层是 H2 还是 MySQL。** 验证路径：H2 上 `98/98`（无回归）→ 真实 MySQL 上 `93/98`。

过程中还踩到两个跨库坑，一并记录：

- **`INFORMATION_SCHEMA.INDEXES` 是 H2 专有视图**，MySQL 的等价物是 `STATISTICS`。仓库里原来只有这一处 schema 索引断言，说明此前所有结构验证都只在 H2 上跑过。
- **裸写标识符会被折成不同大小写**：H2（未开 `DATABASE_TO_LOWER`）折成大写，MySQL 保持小写，而 JDBC 元数据查询是按存储名精确匹配的。所以探测表名要试 `原样/小写/大写` 三个变体（`SchemaProbe.tableVariants`），列名与索引名才用忽略大小写比较。用反引号“兼容两种库”行不通——H2 不把反引号当标识符引号，会直接报表不存在。

## 8. 复现步骤

```powershell
# 1) 起栈（MySQL 8 + 应用容器，Flyway 自动迁移）
Copy-Item .env.example .env      # 改掉示例密码
docker compose up -d --build
docker compose ps                # app / mysql 均 healthy

# 2) 冒烟
pwsh -File scripts/smoke.ps1 -Base http://127.0.0.1:8090

# 3) 造数据（1000 行 = 配额上限；200000 行 = 超配额 200 倍）
#    参考本文件第 4、5 节所用 SQL：用递归 CTE 直接写入 reader_books，
#    或通过 API 逐条创建（受配额限制，最多 1000 条）

# 4) 压测：自行准备客户端（wrk / hey / JMeter 均可），
#    建议至少记录 QPS、p50、p95、p99 与错误数四项。
```

## 9. 已知未覆盖

- **数据库 TLS**：`mysql` profile 默认 `sslMode=VERIFY_IDENTITY`，本次用 `mysql-local` 关闭 TLS 连接本机容器，未做真实 CA/证书握手验证。
- **公网部署**：未做 Nginx 反代、HTTPS、备案与公网可达性验证；本文件的延迟数字来自本机回环。
- **长稳压测**：最长只跑了 20 秒，未做小时级稳定性、内存增长与连接泄漏观察。
- **真实数据分布**：压测数据由脚本生成（前缀均匀分布），真实用户的书名/作者分布不同，`q` 命中的行数会变化，延迟也随之变化。
