# API 说明

服务默认地址为 `http://localhost:8080`，请求与响应均为 JSON（UTF-8）。除公开接口外，需在请求头携带 `Authorization: Bearer <token>`。

## 接口一览

| 方法 | 路径 | 鉴权 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/health` | 公开 | 健康检查，返回 `{"status":"ok"}` |
| POST | `/api/auth/register` | 公开 | 注册并登录，成功返回 `201` 与 `{token, expiresAt, user}` |
| POST | `/api/auth/login` | 公开 | 登录，成功返回 `200` 与 `{token, expiresAt, user}` |
| GET | `/api/auth/me` | Bearer | 当前用户 `{id, username, displayName}` |
| POST | `/api/auth/logout` | Bearer | 撤销当前令牌，成功返回 `204` |
| GET | `/api/books` | Bearer | 当前用户的书架列表，支持 `query`、`status`、`sort` |
| POST | `/api/books` | Bearer | 新增书架条目，成功返回 `201` |
| PUT | `/api/books/{id}` | Bearer | 部分更新书架条目，成功返回 `200` |
| DELETE | `/api/books/{id}` | Bearer | 删除书架条目，成功返回 `204` |
| GET | `/api/catalog/books` | Bearer | 馆藏列表（按编号升序） |
| GET | `/api/catalog/books/{id}` | Bearer | 馆藏单条 |
| POST | `/api/catalog/books` | Bearer | 新增馆藏，成功返回 `201` |
| PUT | `/api/catalog/books/{id}` | Bearer | 部分更新馆藏，成功返回 `200` |
| DELETE | `/api/catalog/books/{id}` | Bearer | 删除馆藏，成功返回 `204` |
| GET | `/api/ebooks` | 公开（可匿名） | 三本电子书的元数据；携带有效令牌时附带本人进度 |
| GET | `/api/reader/progress` | Bearer | 当前用户的全部阅读进度 |
| PUT | `/api/reader/progress/{ebookId}` | Bearer | 保存或更新某本电子书的进度 |
| GET | `/api/reader/notes` | Bearer | 当前用户的笔记列表，可选 `ebookId` 过滤 |
| POST | `/api/reader/notes` | Bearer | 新增摘录笔记，成功返回 `201` |
| PUT | `/api/reader/notes/{id}` | Bearer | 部分更新笔记，成功返回 `200` |
| DELETE | `/api/reader/notes/{id}` | Bearer | 删除笔记，成功返回 `204` |

## 约定与错误格式

- 时间字段均为毫秒时间戳（epoch millis）；金额与进度百分比为两位小数的十进制数。
- 请求体采用严格反序列化：未知字段、非法 JSON、类型不匹配（如用数字代替字符串、用小数代替整数）均返回 `400`。
- 错误响应统一为 `{"error": "说明", "fields": {"字段": "问题"}}`，`fields` 仅在字段校验失败时出现。

| 状态码 | 场景 |
| --- | --- |
| `400` | 参数校验失败、未知字段、非法 JSON、非法查询参数 |
| `401` | 未登录、令牌无效 / 过期 / 已撤销；响应头带 `WWW-Authenticate: Bearer` |
| `403` | CORS 来源、方法或请求头不被允许 |
| `404` | 资源不存在或不属于当前用户（两者不区分） |
| `405` / `415` | 方法不支持 / 请求体不是 `application/json` |
| `409` | 用户名已存在、ISBN 重复 |

`/api/ebooks` 是例外：携带无效令牌时按匿名处理，仍返回 `200`，`progress` 为 `null`。

## 账号与令牌

- 用户名：去首尾空白后 3–20 位字母、数字或下划线，唯一性不区分大小写。
- 密码：不去空白，长度 8–72 个字符且 UTF-8 编码不超过 72 字节（BCrypt 上限）。
- 显示名：去空白后 1–30 个字符。
- 令牌为 32 字节随机值（Base64URL），有效期 7 天；数据库只保存其 SHA-256 摘要。登出只撤销当前请求使用的令牌。

## 个人书架

返回对象示例：

```json
{
  "id": "1b0d1c3e-6a0f-4f0e-9a57-6d6a5f1c2b11",
  "title": "被讨厌的勇气",
  "author": "岸见一郎、古贺史健",
  "category": "心理",
  "status": "reading",
  "rating": null,
  "palette": "forest",
  "note": "课题分离，先读到这里。",
  "addedAt": 1766832000000
}
```

- `id` 为 UUID 字符串；`addedAt` 在创建时生成，更新不变。
- `category`：文学、小说、历史、心理、社科、计算机、设计、其他（新建时必填）。
- `status`：`want`、`reading`、`read`。
- `palette`：`forest`、`tomato`、`mustard`、`blue`、`plum`、`sky`。
- `rating`：`null` 或 1–5 的整数，仅在 `status` 为 `read` 时保留；其他状态下写入会被置为 `null`。
- 创建时必填 `title`（1–60 字符）、`author`（1–40 字符）、`category`、`status`、`palette`；`note` 可省略（≤120 字符，默认空字符串）。
- `PUT /api/books/{id}` 只修改请求体中出现的字段；显式传 `note: null` 视为清空笔记，`{}` 不修改任何内容。
- 列表查询：`status` 为空表示全部；`sort` 默认 `recent`（加入时间倒序），`title` 按中文书名排序（JDK `Collator(Locale.CHINA)`），`rating` 按评分从高到低、未评分排最后。
- `query` 按空白分词，多个词之间为 AND，每个词需在书名、作者、分类或笔记之一中出现（忽略大小写，`%`、`_` 按字面匹配）。

## 馆藏图书

返回对象：`{id, title, author, category, isbn, price, stock}`，`id` 为数字，`isbn` 可为 `null`。

- `title` 1–100 字符，`author` 1–60 字符，`category` 可省略或留空（默认“其他”，最长 30 字符）。
- `isbn` 可留空；填写时去除空白与连字符并转大写，需为 10 位（末位可为 `X`）或 13 位数字，仅校验格式、不校验校验位。非空 ISBN 全局唯一，重复返回 `409`；空 ISBN 可多条并存。更新时传 `isbn: null` 或空字符串表示清空。
- `price` 必填，0–999999.99，最多两位小数；`stock` 必填，非负整数。
- 更新为部分更新；馆藏对所有登录用户共享，不区分角色。

## 电子书目录

`GET /api/ebooks` 从内置目录返回三本书（顺序固定），不查询数据库，也不包含正文：

| id | 书名 | 原书名 | 作者 | 分类 | 章节 | 文件名 |
| --- | --- | --- | --- | --- | --- | --- |
| `alice` | 爱丽丝漫游奇境 | Alice's Adventures in Wonderland | 刘易斯·卡罗尔 / Lewis Carroll | 幻想文学 | 12 | `alice.epub` |
| `pride-prejudice` | 傲慢与偏见 | Pride and Prejudice | 简·奥斯汀 / Jane Austen | 情感小说 | 61 | `pride-prejudice.epub` |
| `sherlock-holmes` | 福尔摩斯冒险史 | The Adventures of Sherlock Holmes | 阿瑟·柯南·道尔 / Arthur Conan Doyle | 推理小说 | 12 | `sherlock-holmes.epub` |

对象字段：`id, title, originalTitle, author, originalAuthor, published, category, language, palette, monogram, chapters, epochs, filename, file, sourceUrl, license, blurb, progress`。`file` 为前端约定的静态资源路径（如 `assets/ebooks/alice.epub`），本服务不托管这些文件；`sourceUrl` 指向 Project Gutenberg 对应作品页。

## 阅读进度与笔记

- `PUT /api/reader/progress/{ebookId}`，请求体 `{"location": "epubcfi(...)", "percentage": 12.5}`。`ebookId` 须在目录中，否则 `404`；`location` 可省略（≤255 字符）；`percentage` 必填，0–100，四舍五入保留两位小数。同一用户同一本书只保留一行。
- `GET /api/reader/progress` 返回 `[{ebookId, location, percentage, updatedAt}]`，按 `ebookId` 升序。
- `POST /api/reader/notes`，请求体 `{"ebookId":"alice","excerpt":"原文摘录","comment":"批注","location":"epubcfi(...)","percentage":12.5}`。`ebookId` 必填且须在目录中（否则 `400`）；`excerpt` 必填，1–1000 字符；`comment` ≤500 字符（默认空）；`location` ≤255 字符（默认空）；`percentage` 可省略（默认 `0.00`），范围 0–100。
- `PUT /api/reader/notes/{id}` 仅接受 `excerpt`、`comment`、`location`、`percentage`；`excerpt` 不能为空，`comment` / `location` 传 `null` 表示清空，`percentage` 传 `null` 报字段错误；`ebookId` 与 `createdAt` 不可修改。
- `GET /api/reader/notes?ebookId=alice` 返回 `[{id, ebookId, excerpt, comment, location, percentage, createdAt}]`，按 `createdAt` 倒序、同时间按 `id` 倒序；过滤值不在目录中返回 `400`。
- 进度与笔记的所有 SQL 都带当前用户的 `user_id` 条件，访问他人数据与不存在数据同样返回 `404`。

## curl 示例

以下示例在 Git Bash / WSL 中执行，需要 `curl` 和 `jq`。

```bash
BASE=http://localhost:8080
DEMO_TOKEN=$(curl -s -X POST "$BASE/api/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"username":"demo","password":"demo1234"}' | jq -r .token)

# 书架：筛选已读并按评分排序
curl -s -G "$BASE/api/books" \
  -H "Authorization: Bearer $DEMO_TOKEN" \
  --data-urlencode "status=read" --data-urlencode "sort=rating"

# 注册新用户并直接拿到令牌
TOKEN=$(curl -s -X POST "$BASE/api/auth/register" \
  -H "Content-Type: application/json" \
  -d '{"username":"reader_01","password":"a-strong-password","displayName":"读者一号"}' | jq -r .token)

# 新增书架条目
BOOK_ID=$(curl -s -X POST "$BASE/api/books" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"小王子","author":"圣埃克苏佩里","category":"文学","status":"read","rating":5,"palette":"sky","note":"驯养与责任"}' | jq -r .id)

# 修改评分
curl -s -X PUT "$BASE/api/books/$BOOK_ID" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"rating":4}'

# 新增馆藏
curl -s -X POST "$BASE/api/catalog/books" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"代码整洁之道","author":"Robert C. Martin","category":"计算机","isbn":"978-0132350884","price":89.00,"stock":3}'

# 保存阅读进度
curl -s -X PUT "$BASE/api/reader/progress/alice" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"location":"epubcfi(/6/4[alice-01]!/4/2/2/1:0)","percentage":12.5}'

# 新增摘录笔记
curl -s -X POST "$BASE/api/reader/notes" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"ebookId":"alice","excerpt":"What a curious feeling!","comment":"第一次变小","location":"epubcfi(/6/4[alice-01]!/4/2/2/1:0)","percentage":12.5}'

# 登出当前令牌
curl -s -o /dev/null -w "%{http_code}\n" -X POST "$BASE/api/auth/logout" \
  -H "Authorization: Bearer $TOKEN"
```

PowerShell 7 中等价的登录写法：

```powershell
$login = @{ username = 'demo'; password = 'demo1234' } | ConvertTo-Json
$token = (Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/api/auth/login' -ContentType 'application/json; charset=utf-8' -Body ([Text.Encoding]::UTF8.GetBytes($login))).token
Invoke-RestMethod -Uri 'http://localhost:8080/api/books' -Headers @{ Authorization = "Bearer $token" }
```
