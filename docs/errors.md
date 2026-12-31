# 错误码与错误响应约定

> 与代码中的 `ApiError`、`RateLimitException`、`ApiExceptionHandler`、`ApiErrorController`、`SecurityConfig` 保持一致。
> 接口级的状态码声明见 [`docs/API.md`](API.md)（由 `docs/openapi.json` 自动生成），本文解释每个状态的来源、响应体与判定口径。

## 1. 统一错误体

除 204 无响应体外，所有错误都返回 JSON 对象（`Content-Type: application/json`）：

```json
{ "error": "中文错误消息" }
```

字段校验失败（HTTP 400）时额外带 `fields`，键为请求字段名，值为中文说明；未出现的字段表示通过校验：

```json
{ "error": "请求参数校验失败", "fields": { "size": "每页数量需为 1–100 的整数" } }
```

- `error` 恒为非空中文消息；`fields` 仅 400 字段校验失败时出现（`@JsonInclude(NON_NULL)`，值为 null 时不序列化）。
- 字段校验会**一次收集所有出错字段**后一起返回，而不是遇到第一个错误就停止。
- 所有响应（含 401/403/429/500）都带响应头 `X-Request-Id`；错误日志中有同一 `requestId`。
- Spring Security 层直接写出的 401/403 同样使用 `ApiError` 结构；401 另带 `WWW-Authenticate: Bearer`。

## 2. 状态码总表

| 状态码 | 含义 | 响应体 | 关键响应头 |
| --- | --- | --- | --- |
| 400 | 参数/字段校验失败、请求体不是合法 JSON、参数类型错误、缺少必填参数 | `ApiError`（字段级错误带 `fields`） | `X-Request-Id` |
| 401 | 未登录、令牌缺失/非法/过期/已撤销（含 logout-all 之后）；登录用户名或密码错误 | `ApiError` | `WWW-Authenticate: Bearer`、`X-Request-Id` |
| 403 | 已登录但角色不足（普通 reader 调用馆藏写操作，或访问 admin 专属的可观测性端点） | `ApiError` | `X-Request-Id` |
| 404 | 资源不存在；个人书架/进度/笔记中“不属于当前用户”与“不存在”统一返回 404，不泄露他人数据是否存在 | `ApiError` | `X-Request-Id` |
| 405 | 请求方法不受支持（同时返回 `Allow` 头列出支持的方法） | `ApiError`（`请求方法不受支持`） | `Allow`、`X-Request-Id` |
| 406 | 客户端 `Accept` 头无法生成可接受的响应类型 | `ApiError`（`无法生成可接受的响应类型`） | `X-Request-Id` |
| 409 | 注册用户名冲突（大小写不敏感，统一提示不确认占用）、馆藏 ISBN 重复、个人书架/阅读笔记配额已满 | `ApiError` | `X-Request-Id` |
| 412 | 书架 `PUT` 携带的 `If-Match` 与当前 `version` 不一致（乐观锁冲突） | `ApiError` | `X-Request-Id` |
| 415 | `Content-Type` 不受支持（携带请求体的接口仅接受 `application/json`） | `ApiError`（`不支持的请求内容类型，请使用 application/json`） | `X-Request-Id` |
| 429 | 登录失败限流或客户端 IP 的注册/登录请求配额超限 | `RateLimitError` | `Retry-After`（秒）、`X-Request-Id` |
| 500 | 未预期内部错误；响应不暴露异常细节与堆栈 | `ApiError` | `X-Request-Id` |

> Spring MVC 的 404（无匹配路由）由 `ApiErrorController` 输出 `{"error":"接口或资源不存在"}`；不存在的静态资源/错误分发同样走该控制器。

## 3. 429 限流（`RateLimitError`）

```json
{
  "error": "登录失败次数过多，请稍后再试",
  "retryAfter": 842,
  "retryAfterSeconds": 842,
  "retryAfterUnit": "seconds"
}
```

- 登录失败键为 `（trim 后的小写用户名, 客户端 IP）`：固定 15 分钟（900 秒）窗口，最多 5 次失败。第 1–5 次失败返回 401 并计数；**第 6 次起**以及锁定期内的**任何**尝试（包括正确密码）返回 429，不校验密码、不签发令牌、不延长窗口。成功登录清除这个失败计数键。
- 客户端 IP 配额：`POST /api/auth/login` 每 IP 每 15 分钟最多 60 次请求（成功和失败都计数）；`POST /api/auth/register` 每 IP 每小时最多 10 次请求。超过配额时返回 429，`error` 为 `请求过于频繁，请稍后再试`，不会进入密码校验或注册流程。
- 客户端 IP 默认取 `HttpServletRequest.getRemoteAddr()`；只有直连对端属于 `TRUSTED_PROXIES`（IP 或 CIDR 列表）时，才解析 `X-Forwarded-For` 并从右向左取最近的非可信地址。只有受控反向代理部署才配置此项，默认列表为空、不信任任何转发头。
- `retryAfter` 与 `retryAfterSeconds` 相等，为当前固定窗口剩余秒数；`retryAfterUnit` 固定 `"seconds"`；`Retry-After` 响应头为同一整数值。各独立键的窗口互不影响。
- 登录失败记录表 `login_attempts` 按 `(username, client_ip)` 主键存储，另有窗口起始时间索引；IP 配额表 `auth_rate_limits` 按 `(scope, rate_key, window_start)` 主键存储。两表都只存计数、时间与 IP/用户名键，不存密码或令牌，过期行由每日定时任务清理。

## 4. 各接口的 400 字段键（`fields`）

| 接口 | 可能的 `fields` 键 | 说明 |
| --- | --- | --- |
| `POST /api/auth/register` | `username`、`password`、`displayName` | 用户名 trim 后 3–20 位字母/数字/下划线；密码 8–72 字符且 UTF-8 ≤72 字节（不 trim）；显示名 trim 后 1–30 字符 |
| `POST /api/auth/login` | `username`、`password` | 仅判空（用户名空白、密码空串）→ 400；凭据错误 → 401 `用户名或密码不正确`；锁定期 → 429 |
| `GET /api/books`（带 `page` 或 `size`） | `page`、`size`、`q`、`query`、`sort`、`status` | `page` 整数且 ≥1（错误消息 `页码必须为大于等于 1 的整数`）；`size` 整数 1–100、缺省 20（`每页数量需为 1–100 的整数`）；`q` trim 后 ≤40 字符（`搜索关键词不能超过 40 个字符`）；旧 `query` trim 后 ≤40 字符、≤8 个词；`sort` ∈ recent/title/rating；`status` ∈ want/reading/read、空串视为不筛选。非整数、小数、溢出均 400；可同时返回多个字段错误 |
| `GET /api/books`（不带 page/size，旧模式） | `sort`、`status`、`query` 等 | 旧数组模式同样校验 `sort` 白名单、`status` 与 `query` 上限；不解析 `page/size` |
| `POST/PUT /api/books` | `title`、`author`、`category`、`status`、`rating`、`palette`、`note` | 个人书架：书名 1–60、作者 1–40、分类 ≤30、状态 want/reading/read、评分 1–5 的整数（仅 read 状态有效）、配色、笔记 ≤120 字符；`PUT` 未出现的字段不校验 |
| `PUT /api/books/{id}` 的 `If-Match` 头 | 无 `fields` | 可选，须为带双引号的非负整数版本号（如 `"0"`）；格式非法返回 400，版本落后/超前返回 412，不携带时保持兼容的最后写入生效 |
| `POST/PUT /api/catalog/books` | `title`、`author`、`category`、`isbn`、`price`、`stock` | 馆藏：书名 1–100、作者 1–60、分类 ≤30、ISBN 10 位（末位可为 X）或 13 位数字、价格 ≥0 且 ≤999999.99 且最多两位小数、库存 ≥0 整数 |
| `PUT /api/reader/progress/{ebookId}` | `ebookId`、`location`、`percentage` 等 | `ebookId` 必须属于电子书目录；`location` 长度上限见 `ReaderService.MAX_LOCATION`；百分比非法值由校验拒绝；路径中 ebookId 不存在 → 404 `电子书不存在` |
| `POST/PUT /api/reader/notes` | `ebookId`、`excerpt`、`comment`、`location` | `ebookId` 必须存在；摘录、批注、位置超长按各自上限报错 |

> 请求体不是合法 JSON、字段类型不匹配：400 `{"error":"请求体不是合法的 JSON，或字段类型不正确"}`（无 `fields`）。
> 查询参数类型不匹配（如 `page=abc`）：400 `{"error":"请求参数类型不正确","fields":{"page":"参数类型不正确"}}`。
> 缺少必填查询参数：400 `{"error":"缺少必填的请求参数","fields":{"<参数名>":"缺少必填参数"}}`。

## 5. 各状态的常见消息（节选，均为 `error` 字段原文）

| 状态码 | 消息 | 触发场景 |
| --- | --- | --- |
| 400 | `请求参数校验失败` | 字段校验失败（配 `fields`） |
| 400 | `请求体不是合法的 JSON，或字段类型不正确` | 请求体无法解析或字段类型错误 |
| 401 | `未登录或登录已过期，请先登录` | 未带令牌、令牌非法/过期、`logout`/`logout-all` 之后、令牌被逐出（同一用户超过 10 个活跃令牌）或令牌所属用户已不存在 |
| 401 | `用户名或密码不正确` | 登录时用户不存在或密码不匹配（两种情况消息与 BCrypt 开销一致，防账号枚举） |
| 403 | `没有访问该资源的权限` | 已登录但角色不是 admin：`POST/PUT/DELETE /api/catalog/books...`、`/actuator/info`、`/actuator/metrics/**` |
| 404 | `图书不存在` | 个人书架 `PUT/DELETE /api/books/{id}`：不存在或属于其他用户 |
| 404 | `馆藏图书不存在` | 馆藏 `GET/PUT/DELETE /api/catalog/books/{id}` |
| 404 | `电子书不存在` | 进度 `PUT /api/reader/progress/{ebookId}` 的路径参数不在目录中 |
| 404 | `笔记不存在` | 笔记 `PUT/DELETE /api/reader/notes/{id}`：不存在或属于其他用户 |
| 404 | `接口或资源不存在` | 未匹配的路径、未知静态资源 |
| 409 | `用户名已被占用，或注册暂时未能完成，请稍后重试或直接登录` | 注册时用户名大小写不敏感重复、并发注册由唯一约束兜底或写入失败；统一提示不确认占用 |
| 409 | `ISBN 已存在于馆藏中` | 馆藏新增或修改后 ISBN 与其他馆藏记录重复（含并发写入兜底） |
| 409 | `个人书架已达上限（1000 本），请先删除部分条目` / `阅读笔记已达上限（5000 条），请先删除部分笔记` | 用户配额已满（数字由配置决定） |
| 412 | `图书已被其他请求修改，请刷新后重试` | 书架 `PUT` 的 `If-Match` 与当前 `version` 不一致 |
| 429 | `登录失败次数过多，请稍后再试` | 登录失败限流，配 `RateLimitError` 字段与 `Retry-After` |
| 429 | `请求过于频繁，请稍后再试` | 每 IP 的注册/登录请求配额超限，配 `RateLimitError` 字段与 `Retry-After` |
| 500 | `服务器内部错误，请稍后重试` | 未预期异常（日志记录异常类名与 requestId，响应不泄露细节与堆栈） |

## 6. 与角色的关系（401 / 403 的边界）

- **401** = 没有有效身份：缺令牌、令牌非法、已过期、已撤销（登出、`logout-all`、被逐出）、用户不存在。
- **403** = 身份有效但角色不够：只有 `reader` 角色时调用馆藏写接口或访问 admin 专属可观测性端点。角色来自服务端 `users.role`（`reader` / `admin`），请求体或请求头中携带的角色字段一律不参与授权判定。
- 普通 `reader` 可以完整使用：自己的书架（增删改查）、阅读进度与笔记、读取电子书目录与馆藏目录、`GET /api/auth/me`、`POST /api/auth/logout`、`POST /api/auth/logout-all`。

## 7. 可观测性与错误定位

- 响应头 `X-Request-Id` 与错误日志中的 `requestId=...` 一致；日志行格式为
  `requestId=<id> method=<METHOD> path=<path> status=<status> durationMs=<毫秒>`。
- 客户端可传入 `X-Request-Id`（`^[A-Za-z0-9._-]{1,64}$`）；非法值（含换行、超长、空格等）不会回显也不会进日志，服务端会生成新的 UUID。
- 日志不记录请求体、密码明文、令牌明文或 `Authorization` 头；查询串也不进请求日志。
- 公开探活：`GET /api/health`（应用自检）与 `GET /actuator/health`（仅聚合状态 `{"status":"UP"}`，公开）。`/actuator/info` 与 `/actuator/metrics/**` 仅 `ROLE_ADMIN`：匿名 401、reader 403、admin 200。
