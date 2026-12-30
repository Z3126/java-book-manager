# 图书管理与个人阅读工作台（java-book-manager）

一个基于 Spring Boot 的图书管理与阅读同步后端。项目提供账号认证、个人书架、馆藏图书管理，以及电子书目录、阅读进度和摘录笔记的同步接口；同时保留了早期用 Java 控制台实现的课程设计版本。

本仓库只包含后端代码、SQL 脚本与测试，不包含前端页面和 EPUB 文件。

## 功能

- **账号**：注册、登录、查询当前用户、登出。密码使用 BCrypt 哈希保存；登录签发随机 Bearer 令牌，有效期 7 天，服务端只保存令牌的 SHA-256 摘要。
- **个人书架**：每个用户独立维护书架条目（书名、作者、分类、阅读状态、评分、配色、笔记），支持关键词搜索、状态筛选，以及按加入时间、书名或评分排序。
- **馆藏图书**：书名、作者、分类、ISBN、价格、库存的增删改查。ISBN 会去除空白和连字符后统一格式并保持唯一。馆藏与个人书架是两套独立数据。
- **电子书目录**：内置三本公版书的元数据（爱丽丝漫游奇境、傲慢与偏见、福尔摩斯冒险史），匿名可读；登录后返回当前用户自己的阅读进度。目录只含元数据，不含正文。
- **阅读同步**：阅读进度按用户和电子书唯一保存（位置与百分比）；摘录笔记支持增删改查。所有数据按用户隔离。
- **演示数据**：首次启动时创建一个演示账号及示例书架、进度和笔记，便于直接体验接口。
- **控制台程序**：原 `Main → LibraryConsole → BookValidator → BookDaoImpl` 链路和对应测试保留，可单独连接 MySQL 使用。

## 技术栈

| 类别 | 选型 |
| --- | --- |
| 语言与构建 | Java 17（`--release 17`）、Maven 3.9+ |
| 框架 | Spring Boot 3.4.4、Spring Web MVC、Spring JDBC、Spring Security、Bean Validation |
| 数据库 | 默认与测试使用 H2 2.3.232（MySQL 兼容模式）；另提供 MariaDB、MySQL 的 profile 与驱动 |
| 测试 | JUnit 5、MockMvc、Spring Boot Test |

数据访问直接使用 `JdbcTemplate` 和手写 SQL，没有引入 JPA 或其他 ORM。

## 架构

```text
HTTP 请求
   │
   ▼
SecurityHeadersFilter ──► ApiCorsFilter ──► Spring Security 过滤器链（TokenAuthenticationFilter）
   │
   ▼
Controller（api/）──► Service（service/）──► JdbcTemplate ──► H2 / MariaDB / MySQL
   │
   └── 异常与错误路由：ApiExceptionHandler / ApiErrorController ──► 统一 JSON 错误
```

过滤器位于安全链之前，因此鉴权失败、CORS 拒绝等错误响应同样带有安全响应头。业务异常由 `ApiExceptionHandler` 统一转换为 `{"error": "...", "fields": {...}}`，不返回堆栈。

```text
java-book-manager/
├─ pom.xml
├─ db.properties.example        旧控制台连接配置示例
├─ docs/
│  ├─ API.md                    接口字段、校验规则与 curl 示例
│  └─ console.md                旧控制台运行说明
├─ sql/
│  ├─ schema.sql                旧控制台 MySQL 建表脚本
│  └─ seed.sql                  旧控制台示例图书
├─ src/main/resources/
│  ├─ application.yml           默认 H2 配置
│  ├─ application-mariadb.yml
│  ├─ application-mysql.yml
│  └─ schema.sql                REST 服务建表脚本（启动时执行，幂等）
├─ src/main/java/com/github/z3126/library/
│  ├─ ReadingWorkspaceApplication.java   REST 服务启动类
│  ├─ Main.java / LibraryConsole.java    旧控制台入口与菜单
│  ├─ api/          控制器、统一异常处理与错误结构
│  ├─ config/       安全配置、CORS 过滤器、安全响应头、Jackson 配置
│  ├─ security/     认证用户、令牌服务与 Bearer 认证过滤器
│  ├─ service/      认证、书架、馆藏、电子书目录、阅读同步、演示数据初始化
│  ├─ dto/          请求与响应对象
│  ├─ model/        旧控制台的 Book 与 BookValidator
│  ├─ dao/          旧控制台的 BookDao 与 BookDaoImpl
│  └─ util/         旧控制台的数据库连接配置
└─ src/test/java/     REST 集成测试与控制台测试
```

## 快速开始

环境要求：JDK 17 或更高版本、Maven 3.9 或兼容版本，不需要安装数据库。

```powershell
mvn test
mvn package
java -jar target/book-manager.jar
```

- 服务默认监听 `8080` 端口，可用 `curl http://localhost:8080/api/health` 确认启动成功。
- 默认使用 H2 文件数据库 `./data/reading-workspace`（相对启动目录，首次启动自动创建，已在 `.gitignore` 中忽略）。
- 启动时自动执行 `src/main/resources/schema.sql`（仅 `CREATE TABLE IF NOT EXISTS`，重复执行不会清空数据）。
- `mvn package` 生成可执行 JAR：`target/book-manager.jar`。

### 配置项

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | HTTP 端口 |
| `DB_URL` | `jdbc:h2:file:./data/reading-workspace;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH` | JDBC 连接串 |
| `DB_USERNAME` | `sa` | 数据库用户 |
| `DB_PASSWORD` | 空 | 数据库密码 |
| `DB_DRIVER_CLASS_NAME` | `org.h2.Driver` | JDBC 驱动类，使用 H2 时无需修改 |

也可以用 Spring Boot 的标准方式覆盖，例如 `java -jar target/book-manager.jar --server.port=9090`。

### 演示账号

启动时若数据库中不存在 `demo` 用户，`DemoDataInitializer` 会创建账号 `demo`（密码 `demo1234`，显示名“演示读者”），并写入 8 本书架条目以及电子书 `alice` 的一条示例进度和一条示例笔记。`demo` 已存在时整体跳过，不覆盖已有数据；新注册用户的书架、进度和笔记均为空。

> `demo` / `demo1234` 是公开的演示账号，密码很弱，仅用于本地体验接口，不要用于存放真实数据。后端没有关闭演示数据初始化的配置项，正式部署前应移除或修改 `DemoDataInitializer`。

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

接口清单、字段说明、校验规则和可直接执行的 curl 示例见 [docs/API.md](docs/API.md)。下面是最短的上手流程：

```bash
BASE=http://localhost:8080

# 登录演示账号
TOKEN=$(curl -s -X POST "$BASE/api/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"demo1234"}' | jq -r .token)

# 查看已读书架，按评分排序
curl -s -G "$BASE/api/books" \
  -H "Authorization: Bearer $TOKEN" \
  --data-urlencode "status=read" --data-urlencode "sort=rating"
```

响应统一为 JSON，字段错误时返回 `400` 和字段级说明，未登录或令牌失效返回 `401`，访问不存在的资源或他人资源返回 `404`。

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

- 两个 profile 中 `DB_URL` 默认指向 `127.0.0.1:3306/reading_workspace`，`DB_USERNAME` 为 `reading_app`，`DB_PASSWORD` 为空，只适合本机开发起步。
- `mysql` profile 默认连接串带有 `useSSL=false`，生产环境应启用 TLS 并去掉该参数。
- 表结构由 `src/main/resources/schema.sql` 自动创建；`sql/` 下的旧脚本针对旧控制台的 `library_db.books`，与 REST 服务互不影响。
- 开发时曾在本机 MariaDB 10.11 实例上对 `mariadb`、`mysql` 两个 profile 做过接口与重启持久化验证，但验证脚本未随仓库提供；尚未在真实的 MySQL 8 服务器上测试。部署前请在目标数据库版本上重新跑一遍。

## 安全设计

- 密码只保存 BCrypt 哈希；登录失败统一返回“用户名或密码不正确”，不区分账号是否存在。
- 令牌为 32 字节 `SecureRandom` 随机值，只在签发时返回一次明文，数据库保存 SHA-256 摘要，7 天过期；登出只删除当前令牌。
- 使用 Bearer 令牌而非 Cookie，安全配置为 `STATELESS` 并关闭 CSRF。
- 个人书架、阅读进度、笔记的每条 SQL 都带当前用户的 `user_id` 条件；访问他人数据与不存在的数据均返回 `404`。SQL 全部参数化，搜索中的 `%`、`_` 按普通字符匹配。
- CORS 仅允许 `http://localhost:<任意端口>`、`http://127.0.0.1:<任意端口>` 和 `https://z3126.github.io`，不允许携带凭据；其他来源的跨域请求返回 `403`。
- 响应统一设置 `X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Cache-Control: no-store`、`Referrer-Policy: no-referrer`、`Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` 等响应头，不返回 `Server` 头，不向客户端暴露异常堆栈。

## 测试与验证

```powershell
mvn test        # 全部自动化测试
mvn package     # 重新运行测试并构建可执行 JAR
```

2026-12-30 在 JDK 25.0.3、Maven 3.9.11 下执行 `mvn test`，共 52 项测试全部通过：Failures 0、Errors 0、Skipped 0。测试使用内存 H2 数据库，不依赖外部数据库，也不会读写默认的 H2 文件数据。

| 测试类 | 数量 | 覆盖内容 |
| --- | --- | --- |
| `AuthApiIntegrationTest` | 7 | 注册与 BCrypt 落库、参数校验与未知字段拒绝、登录失败信息统一、登出只撤销当前令牌、过期令牌处理 |
| `BooksApiIntegrationTest` | 6 | 书架增删改查、评分规则、部分更新、跨用户隔离、搜索与排序 |
| `CatalogApiIntegrationTest` | 5 | 馆藏增删改查、ISBN 规范化与重复冲突、价格库存校验、与书架数据独立 |
| `ReaderApiIntegrationTest` | 7 | 电子书目录与匿名访问、进度 upsert、笔记增删改查、跨用户隔离 |
| `DemoDataIntegrationTest` | 2 | 演示数据内容、初始化幂等、新用户数据为空 |
| `SecurityAndCorsIntegrationTest` | 5 | 公开与受保护端点、错误 JSON 结构、安全响应头、CORS 允许与拒绝场景 |
| `SchemaIntegrationTest` | 1 | 建表脚本重复执行不丢数据、表与约束完整 |
| `BookValidatorTest` | 9 | 字段整理、ISBN 格式、价格与库存校验（旧控制台） |
| `BookDaoImplTest` | 7 | 增删改查、可空 ISBN、唯一约束、通配符转义（旧控制台） |
| `LibraryConsoleTest` | 3 | 菜单流程、非法输入、修改与删除确认（旧控制台） |

REST 部分 33 项，旧控制台部分 19 项。

## 旧控制台

原控制台入口为 `com.github.z3126.library.Main`，通过 JDBC 连接 MySQL，运行时需要 `books` 表已存在。编译、启动方式与配置优先级见 [docs/console.md](docs/console.md)。

## 已知范围与限制

- 只有访问令牌，没有刷新令牌、续期、密码找回、邮箱验证、登录限流或账号锁定。
- 列表接口一次返回全部结果，没有分页；馆藏对所有登录用户共享，没有角色和写权限区分。
- 后端只保存电子书元数据和用户的阅读数据，不存储、不解析也不托管 EPUB 正文；前端页面与静态资源不在本仓库内，`/api/ebooks` 返回的 `file` 字段只是约定路径。
- ISBN 只校验格式（10 位或 13 位），不校验校验位。
- 默认的 H2 文件数据库和公开演示账号仅适合本地演示；`mysql` profile 尚未在真实 MySQL 8 上验证。
- CORS 来源为硬编码白名单，部署到其他域名时需修改 `ApiCorsFilter`。

## 作者

- GitHub：[Z3126](https://github.com/Z3126)
- 仓库：[Z3126/java-book-manager](https://github.com/Z3126/java-book-manager)
