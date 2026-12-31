# Reading Workspace API（v1.0.0）

> 本文件由 `node scripts/generate-api-docs.mjs` 从 [`docs/openapi.json`](openapi.json) 自动生成，请勿手工编辑。
> 更新流程：`mvn -B -DskipTests package && node scripts/export-openapi.mjs && node scripts/generate-api-docs.mjs`。
> `docs/openapi.json` 由打包后的应用真实 `/v3/api-docs` 导出并按键名排序；测试 `OpenApiContractIntegrationTest` 会校验它与实时 `/v3/api-docs` 一致。

OpenAPI：`3.1.0`

## 概览

阅读工作台后端 REST API：账号与角色（reader/admin）、个人书架（分页/排序/搜索下推）、馆藏目录、阅读进度与摘录笔记、电子书目录。身份认证为 Bearer 不透明令牌（服务端只存 SHA-256 哈希，有效期 7 天）。所有错误响应统一为 {"error":"中文消息"}，字段校验失败时附带 fields；限流响应（429）另含 retryAfter/retryAfterSeconds（秒）。每次响应都回传 X-Request-Id。本文件由应用运行时生成，docs/openapi.json 是它的规范化快照，docs/API.md 由脚本从快照生成。

## 服务器

| URL | 说明 |
| --- | --- |
| `/` | 当前部署实例（相对路径） |

## 认证方式

- **bearerAuth**（`http` / `bearer`）：登录/注册返回的随机 Bearer 令牌（Authorization: Bearer <token>）；有效期 7 天，每个用户最多保留 10 个活跃令牌（超出逐出最旧），登出只撤销当前令牌，logout-all 撤销全部。

需要认证的接口在请求头携带 `Authorization: Bearer <token>`；令牌由注册（201）或登录（200）返回。标为“公开”的接口无需令牌。

## 目录

- **认证**
  - `POST /api/auth/login` — 登录（用户名 + 密码），签发 Bearer 令牌（公开）
  - `POST /api/auth/logout` — 登出：仅撤销当前请求使用的令牌
  - `POST /api/auth/logout-all` — 撤销当前用户的全部令牌并返回撤销数量
  - `GET /api/auth/me` — 查询当前登录用户
  - `POST /api/auth/register` — 注册新账号（默认 reader 角色）并直接登录（公开）
- **个人书架**
  - `GET /api/books` — 查询个人书架（旧数组 / 分页信封两种响应形态）
  - `POST /api/books` — 新增个人图书
- **shelf-controller**
  - `PUT /api/books/{id}` — 修改个人图书（部分更新）
  - `DELETE /api/books/{id}` — 删除个人图书
- **馆藏目录**
  - `GET /api/catalog/books` — 馆藏目录列表（需登录）
  - `POST /api/catalog/books` — 新增馆藏图书（仅 admin）
- **catalog-controller**
  - `GET /api/catalog/books/{id}` — 馆藏图书详情（需登录）
  - `PUT /api/catalog/books/{id}` — 修改馆藏图书（仅 admin，部分更新）
  - `DELETE /api/catalog/books/{id}` — 删除馆藏图书（仅 admin）
- **电子书**
  - `GET /api/ebooks` — 电子书目录（可匿名；携带令牌时合并个人进度）（公开）
- **系统**
  - `GET /api/health` — 健康检查（公开）（公开）
- **阅读进度与笔记**
  - `GET /api/reader/notes` — 我的摘录笔记列表
  - `POST /api/reader/notes` — 新增摘录笔记
  - `GET /api/reader/progress` — 我的阅读进度列表
- **reader-controller**
  - `PUT /api/reader/notes/{id}` — 修改摘录笔记（部分更新）
  - `DELETE /api/reader/notes/{id}` — 删除摘录笔记
  - `PUT /api/reader/progress/{ebookId}` — 保存或更新某本电子书的阅读进度

## 通用约定

- 请求/响应体编码：`application/json;charset=UTF-8`（无响应体的 204 除外）。
- 每个响应（含 401/403/429/500）都带有响应头 `X-Request-Id`；请求可携带 `X-Request-Id` 以便贯通链路，合法格式 `^[A-Za-z0-9._-]{1,64}$` 时原样回传，否则服务端生成 UUID（非法原值不会回显或写入日志）。
- 错误响应统一为 `ApiError`：`{"error": "中文消息"}`，字段校验失败时附带 `fields`（键=字段名，值=中文说明）；429 限流响应使用 `RateLimitError`（见下）。
- 角色：`reader`（注册默认）与 `admin`（仅 demo 初始账户或运维直接授权）。管理员操作只认服务端角色，不认请求体或请求头中的角色字段。

### HTTP 状态码

| 状态码 | 含义 |
| --- | --- |
| 200 | 成功 |
| 201 | 已创建 |
| 204 | 成功，无响应体 |
| 400 | 请求错误（参数/字段校验失败） |
| 401 | 未登录、令牌无效/过期/已撤销，或登录凭据错误 |
| 403 | 已登录但无权限（角色不足） |
| 404 | 资源不存在（或不属于当前用户） |
| 409 | 冲突 |
| 412 | — |
| 429 | 请求过多（限流，含 Retry-After） |

### 限流响应（429）

### RateLimitError

限流响应（HTTP 429）。登录失败键为（小写用户名，客户端 IP），15 分钟窗口内最多 5 次失败；锁定期内任意尝试（含正确密码）返回本结构。按客户端 IP 的注册/登录请求配额超限时也返回本结构，error 为“请求过于频繁，请稍后再试”；两者均带 Retry-After 响应头，值为当前窗口剩余秒数。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `error` | string | 是 | 中文错误消息 |
| `retryAfter` | integer(int64) | 是 | 需等待的秒数（与 retryAfterSeconds 相等） |
| `retryAfterSeconds` | integer(int64) | 是 | 需等待的秒数（单位：秒） |
| `retryAfterUnit` | string(枚举: seconds) | 是 | retryAfter 的单位，固定为 seconds |

### 错误响应（ApiError）

### ApiError

统一错误响应：error 恒为中文消息；fields 仅在 400 字段校验失败时出现，键为请求字段名、值为中文说明。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `error` | string | 否 | — |
| `fields` | object | 否 | — |

## 接口详情

### 认证

#### `POST /api/auth/login` — 登录（用户名 + 密码），签发 Bearer 令牌

- 认证：公开（无需 Bearer）
- 标签：认证

校验用户名（大小写不敏感）与密码，返回令牌与用户信息。失败统一 401 且不区分账号是否存在。限流：失败键为（小写用户名, 客户端 IP），15 分钟固定窗口内最多 5 次失败；客户端 IP 另限每 15 分钟最多 60 次请求（含成功）。客户端 IP 默认取 remoteAddr，仅当直连对端属于 TRUSTED_PROXIES 时才采信 X-Forwarded-For 中最近的非可信地址。第 6 次及锁定期内的任何尝试（包括正确密码）返回 429，含 Retry-After 响应头与 JSON retryAfter（秒，与 retryAfterSeconds 相同）/retryAfterSeconds/retryAfterUnit=seconds；成功登录清除登录失败计数键；不同 IP 或不同用户名的失败计数互不影响。签发前清理全部过期令牌，且每个用户最多保留 10 个活跃令牌，超出时逐出最旧令牌。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[LoginRequest](#loginrequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `password` | string | 否 | — |
| `username` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [AuthResponse](#authresponse) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 429 | 限流（RateLimitError）：登录失败按（小写用户名, 客户端 IP）在 15 分钟窗口内最多 5 次，锁定期内任何尝试（含正确密码）返回 429；客户端 IP 另受注册（默认每小时 10 次）与登录（默认每 15 分钟 60 次，成功和失败均计数）配额限制，超限返回 error=“请求过于频繁，请稍后再试”。Retry-After 与 JSON 的 retryAfter/retryAfterSeconds 均为当前窗口剩余秒数，retryAfterUnit 固定为 seconds。 | [RateLimitError](#ratelimiterror) |

#### `POST /api/auth/logout` — 登出：仅撤销当前请求使用的令牌

- 认证：需要 `Authorization: Bearer <token>`
- 标签：认证

成功返回 204 空响应体；只撤销本次请求携带的令牌，该用户其他令牌继续有效。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 204 | No Content | — |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

#### `POST /api/auth/logout-all` — 撤销当前用户的全部令牌并返回撤销数量

- 认证：需要 `Authorization: Bearer <token>`
- 标签：认证

需 Bearer。删除当前用户在服务端保存的全部令牌记录（含本次请求使用的令牌），返回 {"revoked": 数量}；之后旧令牌访问任何受保护接口立即 401。其他用户的令牌不受影响。幂等意义上第二次调用因令牌已撤销而返回 401。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [LogoutAllResponse](#logoutallresponse) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

#### `GET /api/auth/me` — 查询当前登录用户

- 认证：需要 `Authorization: Bearer <token>`
- 标签：认证

返回 id、username、displayName、role。role 为 reader（默认）或 admin（仅 demo 初始账户/运维直接授权）。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [UserView](#userview) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

#### `POST /api/auth/register` — 注册新账号（默认 reader 角色）并直接登录

- 认证：公开（无需 Bearer）
- 标签：认证

创建账号并直接签发令牌（HTTP 201）。用户名大小写不敏感唯一；密码使用 BCrypt 哈希保存，绝不写入日志。新账号角色固定为 reader（不可通过请求指定角色）。每客户端 IP 默认每小时最多 10 次注册请求，超限 429；用户名冲突（含大小写变体与并发注册）统一返回同一条 409，不确认该用户名是否已存在。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[RegisterRequest](#registerrequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `displayName` | string | 否 | — |
| `password` | string | 否 | — |
| `username` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 201 | Created | [AuthResponse](#authresponse) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 409 | 冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；或当前用户的个人书架/阅读笔记配额已满。 | [ApiError](#apierror) |
| 429 | 限流（RateLimitError）：登录失败按（小写用户名, 客户端 IP）在 15 分钟窗口内最多 5 次，锁定期内任何尝试（含正确密码）返回 429；客户端 IP 另受注册（默认每小时 10 次）与登录（默认每 15 分钟 60 次，成功和失败均计数）配额限制，超限返回 error=“请求过于频繁，请稍后再试”。Retry-After 与 JSON 的 retryAfter/retryAfterSeconds 均为当前窗口剩余秒数，retryAfterUnit 固定为 seconds。 | [RateLimitError](#ratelimiterror) |

### 个人书架

#### `GET /api/books` — 查询个人书架（旧数组 / 分页信封两种响应形态）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：个人书架

两种响应形态（同一路径，字段/路径与旧前端完全兼容）：① 不带 page 且不带 size：返回旧契约的 JSON 数组 BookView[]（全部条目，无分页）；② 带 page 或 size 任一参数：返回分页信封 {"items":BookView[],"page":int,"size":int,"total":long,"totalPages":int}。分页模式下 total 由 SQL COUNT(*) 得出，数据由 LIMIT/OFFSET 取得；q 为前缀搜索（标题/作者/拼音排序键开头，大小写不敏感），status 为状态筛选，sort 为白名单排序，全部在 SQL 中过滤/排序/计数，不再整表读入内存用 Collator 排序。条目字段（id/title/author/category/status/rating/palette/note/addedAt）在数组与信封 items 中完全一致。旧 query 最多 40 字符、8 个词。非法参数返回 400 JSON（fields.page / fields.size / fields.q / fields.query / fields.sort / fields.status）。BookView 末尾新增整数 version 字段，旧客户端可忽略。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `page` | query | 否 | integer(int32) | 页码，从 1 开始。只要传入 page 或 size 任一参数就进入分页模式；只传 size 时 page 默认 1；非整数、<1 或 int 溢出返回 400（fields.page）。不传 page 且不传 size 时返回旧数组。 |
| `size` | query | 否 | integer(int32) | 每页条数。只传 page 时缺省 20；合法范围 1–100；0、负数、>100、小数、非数字或溢出返回 400（fields.size）。 |
| `query` | query | 否 | string | 旧版搜索参数（保持兼容）：按空白分词、多词 AND，每个词需在标题/作者/分类/笔记之一中以包含方式出现。去除首尾空白后最多 40 字符、8 个词，超出返回 400（fields.query）。分页模式下仅当未传 q（或 q 为空白）时生效；q 与 query 同时出现时以 q 为准。 |
| `q` | query | 否 | string | 前缀搜索关键词（大小写不敏感）：标题、作者或拼音排序键以 q 开头即命中（如 q=三 命中“三体”，q=santi 命中“三体”，q=liu 命中作者 Liu）；% 与 _ 按字面量处理。去除首尾空白后最长 40 字符，超出返回 400（fields.q）。仅分页模式下生效；与 status 之间是 AND。40 字符是固定安全/性能上限，不随 q 的可调配置变化。 |
| `status` | query | 否 | string | 状态筛选：want（想读）\| reading（在读）\| read（已读）；空串或缺省表示不筛选；其他值返回 400（fields.status）。 |
| `sort` | query | 否 | string | 排序白名单（绝不拼接用户输入）：recent（默认）按 added_at 倒序、id 倒序；title 按拼音排序键 title_sort 升序、再按 added_at 倒序、id 倒序（中文书名以拼音字母序统一口径，同音不同字再按加入时间）；rating 按评分降序、未评分（null）统一排最后、同分按 added_at 倒序、id 倒序。其他值返回 400（fields.sort）。旧数组模式与分页模式口径一致，均在 SQL 中完成排序。 |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | 查询成功。不带 page/size 返回 JSON 数组 BookView[]（旧契约）；带 page 或 size 返回 {items,page,size,total,totalPages} 分页信封。条目字段两种形态完全一致。 | oneOf（按请求参数二选一）：BookView[] 或 [BookPage](#bookpage) |
| 400 | 参数校验失败：fields.page（非整数、<1、溢出）、fields.size（非整数、<1、>100、溢出）、fields.q（超过 40 字符）、fields.query（超过 40 字符或 8 个词）、fields.sort（不在 recent\|title\|rating 白名单）、fields.status（不在 want\|reading\|read 白名单）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

响应 `200` 的可能形态（`oneOf`，由是否传 page/size 决定）：

- BookView[]
- [BookPage](#bookpage)

#### `POST /api/books` — 新增个人图书

- 认证：需要 `Authorization: Bearer <token>`
- 标签：个人书架

需登录（reader/admin 都可写自己的书架）。返回 201 与新条目（含 version）；评分仅对 status=read 有意义，其他状态强制为 null。每用户默认最多 1000 本，超限返回 409。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[BookCreateRequest](#bookcreaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `note` | string | 否 | — |
| `palette` | string | 否 | — |
| `rating` | integer(int32) | 否 | — |
| `status` | string | 否 | — |
| `title` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 201 | Created | [BookView](#bookview) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 409 | 冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；或当前用户的个人书架/阅读笔记配额已满。 | [ApiError](#apierror) |

### shelf-controller

#### `PUT /api/books/{id}` — 修改个人图书（部分更新）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：shelf-controller

仅部分更新请求体中出现的字段；addedAt 永不改变；版本在成功变更后递增，空更新不递增；改为非 read 状态时评分自动清空；标题/作者/状态/评分/配色变化后同步刷新排序键。只能操作自己的条目，他人或不存在统一 404。响应带 ETag: "N"；可选 If-Match 头须为带引号的当前 version，不一致返回 412，不带则保持兼容的最后写入生效。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | string | — |
| `If-Match` | header | 否 | string | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[BookUpdateRequest](#bookupdaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `note` | string | 否 | — |
| `palette` | string | 否 | — |
| `rating` | integer(int32) | 否 | — |
| `status` | string | 否 | — |
| `title` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [BookView](#bookview) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |
| 412 | If-Match 与当前 version 不一致（其他请求已修改该图书）。 | [ApiError](#apierror) |

#### `DELETE /api/books/{id}` — 删除个人图书

- 认证：需要 `Authorization: Bearer <token>`
- 标签：shelf-controller

仅能删除自己的条目；成功返回 204 空响应体；他人或不存在返回 404。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | string | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 204 | No Content | — |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

### 馆藏目录

#### `GET /api/catalog/books` — 馆藏目录列表（需登录）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：馆藏目录

需登录（reader 与 admin 都可读）；按 id 升序返回全部馆藏图书。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [CatalogBookView](#catalogbookview)[] |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

#### `POST /api/catalog/books` — 新增馆藏图书（仅 admin）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：馆藏目录

仅 admin（ROLE_ADMIN，来自 users.role=admin）。普通 reader 已登录时返回 403 {"error":"没有访问该资源的权限"}；未登录返回 401。成功返回 201。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[CatalogBookCreateRequest](#catalogbookcreaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `isbn` | string | 否 | — |
| `price` | number | 否 | — |
| `stock` | integer(int32) | 否 | — |
| `title` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 201 | Created | [CatalogBookView](#catalogbookview) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 403 | 已登录但角色不是 admin（普通 reader 调用馆藏写操作）。 | [ApiError](#apierror) |
| 409 | 冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；或当前用户的个人书架/阅读笔记配额已满。 | [ApiError](#apierror) |

### catalog-controller

#### `GET /api/catalog/books/{id}` — 馆藏图书详情（需登录）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：catalog-controller

需登录；不存在返回 404。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | integer(int64) | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [CatalogBookView](#catalogbookview) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

#### `PUT /api/catalog/books/{id}` — 修改馆藏图书（仅 admin，部分更新）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：catalog-controller

仅 admin；普通 reader 返回 403，未登录 401；请求体只包含需要修改的字段（部分更新）；不存在返回 404。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | integer(int64) | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[CatalogBookUpdateRequest](#catalogbookupdaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `isbn` | string | 否 | — |
| `price` | number | 否 | — |
| `stock` | integer(int32) | 否 | — |
| `title` | string | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [CatalogBookView](#catalogbookview) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 403 | 已登录但角色不是 admin（普通 reader 调用馆藏写操作）。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |
| 409 | 冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；或当前用户的个人书架/阅读笔记配额已满。 | [ApiError](#apierror) |

#### `DELETE /api/catalog/books/{id}` — 删除馆藏图书（仅 admin）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：catalog-controller

仅 admin；普通 reader 返回 403，未登录 401；成功返回 204；不存在返回 404。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | integer(int64) | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 204 | No Content | — |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 403 | 已登录但角色不是 admin（普通 reader 调用馆藏写操作）。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

### 电子书

#### `GET /api/ebooks` — 电子书目录（可匿名；携带令牌时合并个人进度）

- 认证：公开（无需 Bearer）
- 标签：电子书

可匿名访问；携带有效 Bearer 时每本电子书附带当前用户的 progress（无进度为 null）。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [EbookView](#ebookview)[] |

### 系统

#### `GET /api/health` — 健康检查（公开）

- 认证：公开（无需 Bearer）
- 标签：系统

公开存活检查，不访问敏感数据，不展示组件细节。生产环境探活请使用本接口；更详细的健康信息见 /actuator/health（公开，仅聚合状态）。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | object（自由键值，见接口说明） |

### 阅读进度与笔记

#### `GET /api/reader/notes` — 我的摘录笔记列表

- 认证：需要 `Authorization: Bearer <token>`
- 标签：阅读进度与笔记

返回当前用户的摘录笔记；可选 ebookId 过滤。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `ebookId` | query | 否 | string | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [NoteView](#noteview)[] |
| 400 | ebookId 参数缺失或过长等参数错误。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

#### `POST /api/reader/notes` — 新增摘录笔记

- 认证：需要 `Authorization: Bearer <token>`
- 标签：阅读进度与笔记

新增摘录笔记，返回 201；每用户默认最多 5000 条，超限返回 409。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[NoteCreateRequest](#notecreaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `comment` | string | 否 | — |
| `ebookId` | string | 否 | — |
| `excerpt` | string | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 201 | Created | [NoteView](#noteview) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 409 | 冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；或当前用户的个人书架/阅读笔记配额已满。 | [ApiError](#apierror) |

#### `GET /api/reader/progress` — 我的阅读进度列表

- 认证：需要 `Authorization: Bearer <token>`
- 标签：阅读进度与笔记

返回当前用户在各电子书上的阅读进度（ebookId、location、percentage、updatedAt）。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [ProgressView](#progressview)[] |
| 400 | ebookId 缺失、ebookId 不在电子书目录中，或进度百分比等字段超出范围。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |

### reader-controller

#### `PUT /api/reader/notes/{id}` — 修改摘录笔记（部分更新）

- 认证：需要 `Authorization: Bearer <token>`
- 标签：reader-controller

部分更新当前用户自己的笔记；他人或不存在返回 404。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | integer(int64) | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[NoteUpdateRequest](#noteupdaterequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `comment` | string | 否 | — |
| `excerpt` | string | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [NoteView](#noteview) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

#### `DELETE /api/reader/notes/{id}` — 删除摘录笔记

- 认证：需要 `Authorization: Bearer <token>`
- 标签：reader-controller

删除当前用户自己的笔记，成功返回 204。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `id` | path | 是 | integer(int64) | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 204 | No Content | — |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

#### `PUT /api/reader/progress/{ebookId}` — 保存或更新某本电子书的阅读进度

- 认证：需要 `Authorization: Bearer <token>`
- 标签：reader-controller

按 ebookId 幂等 upsert；ebookId 必须属于电子书目录。

**参数**

| 名称 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| `ebookId` | path | 是 | string | — |
| `X-Request-Id` | header | 否 | string，格式 `^[A-Za-z0-9._-]{1,64}$` | 可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，原始非法值不会进入响应头或日志。 |

**请求体**（必填）：[ProgressRequest](#progressrequest)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

**响应**

| 状态码 | 说明 | 响应体 |
| --- | --- | --- |
| 200 | OK | [ProgressView](#progressview) |
| 400 | 请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。 | [ApiError](#apierror) |
| 401 | 未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。 | [ApiError](#apierror) |
| 404 | 资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。 | [ApiError](#apierror) |

## 数据结构

> 以下字段表来自 `docs/openapi.json` 的 `components.schemas`（键按字典序）；“必填”指服务端响应中总是出现或请求中必须提供。

### AuthResponse

注册（201）或登录（200）成功后的响应：令牌明文只在此处返回一次。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `expiresAt` | integer(int64) | 否 | 令牌过期时间（epoch 毫秒，自签发起 7 天） |
| `token` | string | 否 | — |
| `user` | [UserView](#userview) | 否 | — |

### BookCreateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `note` | string | 否 | — |
| `palette` | string | 否 | — |
| `rating` | integer(int32) | 否 | — |
| `status` | string | 否 | — |
| `title` | string | 否 | — |

### BookPage

个人书架分页信封：仅当请求带 page 或 size 时返回的响应体。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `items` | BookView[] | 否 | 当前页的个人图书条目（字段与旧数组契约完全一致） |
| `page` | integer(int32) | 否 | 页码，从 1 开始；超出 totalPages 时 items 为空数组 |
| `size` | integer(int32) | 否 | 每页条数（缺省 20，上限 100） |
| `total` | integer(int64) | 否 | 满足筛选/搜索条件的总条数（SQL COUNT(*)） |
| `totalPages` | integer(int32) | 否 | 总页数（total=0 时为 0） |

### BookUpdateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `note` | string | 否 | — |
| `palette` | string | 否 | — |
| `rating` | integer(int32) | 否 | — |
| `status` | string | 否 | — |
| `title` | string | 否 | — |

### BookView

个人书架条目（旧数组模式的元素，也是分页信封 items 的元素）。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `addedAt` | integer(int64) | 否 | — |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `id` | string | 否 | — |
| `note` | string | 否 | — |
| `palette` | string | 否 | — |
| `rating` | integer(int32) | 否 | — |
| `status` | string | 否 | — |
| `title` | string | 否 | — |
| `version` | integer(int32) | 否 | — |

### CatalogBookCreateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `isbn` | string | 否 | — |
| `price` | number | 否 | — |
| `stock` | integer(int32) | 否 | — |
| `title` | string | 否 | — |

### CatalogBookUpdateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `isbn` | string | 否 | — |
| `price` | number | 否 | — |
| `stock` | integer(int32) | 否 | — |
| `title` | string | 否 | — |

### CatalogBookView

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `category` | string | 否 | — |
| `id` | integer(int64) | 否 | — |
| `isbn` | string | 否 | — |
| `price` | number | 否 | — |
| `stock` | integer(int32) | 否 | — |
| `title` | string | 否 | — |

### EbookView

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `author` | string | 否 | — |
| `blurb` | string | 否 | — |
| `category` | string | 否 | — |
| `chapters` | integer(int32) | 否 | — |
| `epochs` | integer(int32) | 否 | — |
| `file` | string | 否 | — |
| `filename` | string | 否 | — |
| `id` | string | 否 | — |
| `language` | string | 否 | — |
| `license` | string | 否 | — |
| `monogram` | string | 否 | — |
| `originalAuthor` | string | 否 | — |
| `originalTitle` | string | 否 | — |
| `palette` | string | 否 | — |
| `progress` | [ProgressView](#progressview) | 否 | — |
| `published` | integer(int32) | 否 | — |
| `sourceUrl` | string | 否 | — |
| `title` | string | 否 | — |

### LoginRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `password` | string | 否 | — |
| `username` | string | 否 | — |

### LogoutAllResponse

logout-all 响应：当前请求所用令牌也随即失效。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `revoked` | integer(int64) | 否 | 本次实际撤销的令牌数量（删除行数） |

### NoteCreateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `comment` | string | 否 | — |
| `ebookId` | string | 否 | — |
| `excerpt` | string | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

### NoteUpdateRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `comment` | string | 否 | — |
| `excerpt` | string | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

### NoteView

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `comment` | string | 否 | — |
| `createdAt` | integer(int64) | 否 | — |
| `ebookId` | string | 否 | — |
| `excerpt` | string | 否 | — |
| `id` | integer(int64) | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

### ProgressRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |

### ProgressView

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `ebookId` | string | 否 | — |
| `location` | string | 否 | — |
| `percentage` | number | 否 | — |
| `updatedAt` | integer(int64) | 否 | — |

### RegisterRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `displayName` | string | 否 | — |
| `password` | string | 否 | — |
| `username` | string | 否 | — |

### UserView

用户信息：role 为 reader（注册默认）或 admin（仅 demo 初始账户或运维直接授权）。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `displayName` | string | 否 | — |
| `id` | integer(int64) | 否 | — |
| `role` | string | 否 | 角色：reader 或 admin。仅 admin 可写馆藏目录。 |
| `username` | string | 否 | — |
