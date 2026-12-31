package com.github.z3126.library.config;

import com.github.z3126.library.api.ApiError;
import com.github.z3126.library.dto.BookDtos;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * OpenAPI 元数据补充（只影响 /v3/api-docs 与由它生成的 docs/openapi.json、docs/API.md，不影响任何运行时行为）。
 * Controller 签名本身不足以表达“同一路径两种响应形态”“403/429 语义”等契约，这里统一补齐，
 * 使 spec 与真实响应字段、错误码保持一致。
 */
@Configuration
public class OpenApiConfig {

    private static final String ERROR_REF = "#/components/schemas/ApiError";
    private static final String RATE_LIMIT_REF = "#/components/schemas/RateLimitError";
    private static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** 无需登录即可访问的操作（与 SecurityConfig 的 permitAll 保持一致）。 */
    private static final Set<String> PUBLIC_OPERATIONS = Set.of(
            "POST /api/auth/register", "POST /api/auth/login", "GET /api/health", "GET /api/ebooks");

    private static final Map<String, String> SUMMARIES = summaries();
    private static final Map<String, String> DESCRIPTIONS = descriptions();
    private static final Map<String, String> TAGS = tags();

    @Bean
    public OpenAPI readingWorkspaceOpenAPI() {
        return new OpenAPI()
                // 显式声明相对路径服务器：避免 springdoc 把“本次请求的 host:port”（例如临时 18090）写进 spec，
                // 这样 docs/openapi.json 与任意端口/部署环境下的 /v3/api-docs 完全一致。
                .addServersItem(new Server().url("/").description("当前部署实例（相对路径）"))
                .info(new Info()
                        .title("Reading Workspace API")
                        .version("1.0.0")
                        .description("阅读工作台后端 REST API：账号与角色（reader/admin）、个人书架（分页/排序/搜索下推）、"
                                + "馆藏目录、阅读进度与摘录笔记、电子书目录。身份认证为 Bearer 不透明令牌（服务端只存 SHA-256 哈希，"
                                + "有效期 7 天）。所有错误响应统一为 {\"error\":\"中文消息\"}，字段校验失败时附带 fields；"
                                + "限流响应（429）另含 retryAfter/retryAfterSeconds（秒）。每次响应都回传 X-Request-Id。"
                                + "本文件由应用运行时生成，docs/openapi.json 是它的规范化快照，docs/API.md 由脚本从快照生成。"))
                .components(new Components().addSecuritySchemes("bearerAuth", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("opaque")
                        .description("登录/注册返回的随机 Bearer 令牌（Authorization: Bearer <token>）；有效期 7 天，"
                                + "每个用户最多保留 10 个活跃令牌（超出逐出最旧），登出只撤销当前令牌，logout-all 撤销全部。")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
                .tags(List.of(
                        new Tag().name("认证").description("注册、登录、当前用户、登出与全部登出。"),
                        new Tag().name("个人书架").description("需要登录；数据按当前用户隔离；管理员与普通用户都可操作自己的书架。"),
                        new Tag().name("馆藏目录").description("馆藏图书管理。读操作需登录；POST/PUT/DELETE 仅管理员（ROLE_ADMIN）。"),
                        new Tag().name("阅读进度与笔记").description("电子书阅读进度与摘录笔记，按当前用户隔离。"),
                        new Tag().name("电子书").description("电子书目录（可匿名访问；携带令牌时合并个人阅读进度）。"),
                        new Tag().name("系统").description("公开健康检查。")));
    }

    @Bean
    public OpenApiCustomizer readingWorkspaceOpenApiCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents();
            if (components == null) {
                components = new Components();
                openApi.setComponents(components);
            }
            addErrorSchemas(components);
            enrichComponentSchemas(components);
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
                String key = method.name() + " " + path;
                applyCommonDocumentation(key, path, method, operation);
            }));
        };
    }

    private void addErrorSchemas(Components components) {
        // BookPage 只出现在 GET /api/books 的 oneOf 响应里（控制器方法返回 Object），需显式注册其模型。
        addModels(components, ApiError.class, BookDtos.BookPage.class);
        Schema<?> apiError = components.getSchemas().get("ApiError");
        if (apiError != null && apiError.getDescription() == null) {
            apiError.setDescription("统一错误响应：error 恒为中文消息；fields 仅在 400 字段校验失败时出现，键为请求字段名、值为中文说明。");
        }
        if (!components.getSchemas().containsKey("RateLimitError")) {
            components.addSchemas("RateLimitError", new Schema<>()
                    .type("object")
                    .description("限流响应（HTTP 429）。登录失败键为（小写用户名，客户端 IP），15 分钟窗口内最多 5 次失败；"
                            + "锁定期内任意尝试（含正确密码）返回本结构。按客户端 IP 的注册/登录请求配额超限时也返回本结构，"
                            + "error 为“请求过于频繁，请稍后再试”；两者均带 Retry-After 响应头，值为当前窗口剩余秒数。")
                    .addProperty("error", new StringSchema().description("中文错误消息"))
                    .addProperty("retryAfter", new IntegerSchema().format("int64").description("需等待的秒数（与 retryAfterSeconds 相等）"))
                    .addProperty("retryAfterSeconds", new IntegerSchema().format("int64").description("需等待的秒数（单位：秒）"))
                    .addProperty("retryAfterUnit", new StringSchema()._enum(List.of("seconds")).description("retryAfter 的单位，固定为 seconds"))
                    .required(List.of("error", "retryAfter", "retryAfterSeconds", "retryAfterUnit")));
        }
    }

    @SuppressWarnings("rawtypes")
    private static void addModels(Components components, Class<?>... classes) {
        for (Class<?> type : classes) {
            Map<String, Schema> models = ModelConverters.getInstance().readAll(type);
            models.forEach((name, schema) -> {
            if (!components.getSchemas().containsKey(name)) {
                components.addSchemas(name, schema);
            }
            });
        }
    }

    private void enrichComponentSchemas(Components components) {
        Map<String, Schema> schemas = components.getSchemas();
        describeSchema(schemas.get("BookPage"), "个人书架分页信封：仅当请求带 page 或 size 时返回的响应体。");
        describeProperty(schemas.get("BookPage"), "items", "当前页的个人图书条目（字段与旧数组契约完全一致）");
        describeProperty(schemas.get("BookPage"), "page", "页码，从 1 开始；超出 totalPages 时 items 为空数组");
        describeProperty(schemas.get("BookPage"), "size", "每页条数（缺省 20，上限 100）");
        describeProperty(schemas.get("BookPage"), "total", "满足筛选/搜索条件的总条数（SQL COUNT(*)）");
        describeProperty(schemas.get("BookPage"), "totalPages", "总页数（total=0 时为 0）");

        describeSchema(schemas.get("BookView"), "个人书架条目（旧数组模式的元素，也是分页信封 items 的元素）。");
        describeSchema(schemas.get("UserView"), "用户信息：role 为 reader（注册默认）或 admin（仅 demo 初始账户或运维直接授权）。");
        describeProperty(schemas.get("UserView"), "role", "角色：reader 或 admin。仅 admin 可写馆藏目录。");
        describeSchema(schemas.get("AuthResponse"), "注册（201）或登录（200）成功后的响应：令牌明文只在此处返回一次。");
        describeProperty(schemas.get("AuthResponse"), "expiresAt", "令牌过期时间（epoch 毫秒，自签发起 7 天）");
        describeSchema(schemas.get("LogoutAllResponse"), "logout-all 响应：当前请求所用令牌也随即失效。");
        describeProperty(schemas.get("LogoutAllResponse"), "revoked", "本次实际撤销的令牌数量（删除行数）");
    }

    private void applyCommonDocumentation(String key, String path, PathItem.HttpMethod method, Operation operation) {
        if (TAGS.containsKey(path)) {
            operation.tags(List.of(TAGS.get(path)));
        }
        String summary = SUMMARIES.get(key);
        if (summary != null) {
            operation.setSummary(summary);
        }
        String description = DESCRIPTIONS.get(key);
        if (description != null) {
            operation.setDescription(description);
        }
        boolean isPublic = PUBLIC_OPERATIONS.contains(key);
        operation.setSecurity(isPublic ? List.of() : List.of(new SecurityRequirement().addList("bearerAuth")));

        // 文档化 X-Request-Id 请求头：无需客户端发送；若发送合法值则原样回传，否则由服务端生成。
        boolean hasHeader = operation.getParameters() != null && operation.getParameters().stream()
                .anyMatch(p -> REQUEST_ID_HEADER.equalsIgnoreCase(p.getName()) && "header".equals(p.getIn()));
        if (!hasHeader) {
            Parameter header = new HeaderParameter()
                    .name(REQUEST_ID_HEADER)
                    .required(false)
                    .description("可选。合法格式：1–64 位字母、数字、点、下划线、连字符（^[A-Za-z0-9._-]{1,64}$）。"
                            + "合法则原样沿用并回传到响应头 X-Request-Id；缺失或非法（含换行等字符）时由服务端生成 UUID，"
                            + "原始非法值不会进入响应头或日志。")
                    .schema(new StringSchema().pattern("^[A-Za-z0-9._-]{1,64}$"));
            operation.addParametersItem(header);
        }
        documentBooksQueryParameters(path, operation);

        ApiResponses responses = operation.getResponses();
        if (responses == null) {
            responses = new ApiResponses();
            operation.setResponses(responses);
        }
        if (!isPublic) {
            addError(responses, "401", "未登录、令牌缺失、非法、已过期、已撤销（含 logout-all 之后），或用户名密码错误时的登录响应。", ERROR_REF);
        }
        if (path.startsWith("/api/catalog/books") && method != PathItem.HttpMethod.GET) {
            addError(responses, "403", "已登录但角色不是 admin（普通 reader 调用馆藏写操作）。", ERROR_REF);
        }
        if (Set.of("POST /api/auth/login", "POST /api/auth/register").contains(key)) {
            addError(responses, "429", "限流（RateLimitError）：登录失败按（小写用户名, 客户端 IP）在 15 分钟窗口内最多 5 次，"
                    + "锁定期内任何尝试（含正确密码）返回 429；客户端 IP 另受注册（默认每小时 10 次）与登录（默认每 15 分钟 60 次，"
                    + "成功和失败均计数）配额限制，超限返回 error=“请求过于频繁，请稍后再试”。Retry-After 与 JSON 的 retryAfter/"
                    + "retryAfterSeconds 均为当前窗口剩余秒数，retryAfterUnit 固定为 seconds。", RATE_LIMIT_REF);
        }
        if (Set.of("POST /api/auth/register", "POST /api/catalog/books", "PUT /api/catalog/books/{id}",
                "POST /api/books", "POST /api/reader/notes").contains(key)) {
            addError(responses, "409", "冲突：注册用户名大小写不敏感重复（统一提示，不确认占用）；馆藏 ISBN 重复；"
                    + "或当前用户的个人书架/阅读笔记配额已满。", ERROR_REF);
        }
        if ("PUT /api/books/{id}".equals(key)) {
            addError(responses, "412", "If-Match 与当前 version 不一致（其他请求已修改该图书）。", ERROR_REF);
        }
        if ("GET /api/books".equals(key)) {
            documentBooks200(operation, responses);
            addError(responses, "400", "参数校验失败：fields.page（非整数、<1、溢出）、fields.size（非整数、<1、>100、溢出）、"
                    + "fields.q（超过 40 字符）、fields.query（超过 40 字符或 8 个词）、"
                    + "fields.sort（不在 recent|title|rating 白名单）、fields.status（不在 want|reading|read 白名单）。", ERROR_REF);
        }
        if (Set.of("POST /api/books", "PUT /api/books/{id}", "POST /api/auth/register", "POST /api/auth/login",
                "PUT /api/reader/progress/{ebookId}", "POST /api/reader/notes", "PUT /api/reader/notes/{id}").contains(key)) {
            addError(responses, "400", "请求体不是合法 JSON、字段类型错误，或字段校验失败（fields 给出字段级中文说明）。", ERROR_REF);
        }
        if (Set.of("PUT /api/books/{id}", "DELETE /api/books/{id}", "PUT /api/reader/progress/{ebookId}",
                "PUT /api/reader/notes/{id}", "DELETE /api/reader/notes/{id}", "GET /api/catalog/books/{id}",
                "PUT /api/catalog/books/{id}", "DELETE /api/catalog/books/{id}").contains(key)) {
            addError(responses, "404", "资源不存在，或不属于当前用户（个人书架/进度/笔记统一 404，不泄露他人数据是否存在）。", ERROR_REF);
        }
        if (path.startsWith("/api/reader/notes") && method == PathItem.HttpMethod.GET) {
            addError(responses, "400", "ebookId 参数缺失或过长等参数错误。", ERROR_REF);
        }
        if (path.startsWith("/api/reader/progress")) {
            addError(responses, "400", "ebookId 缺失、ebookId 不在电子书目录中，或进度百分比等字段超出范围。", ERROR_REF);
        }
    }

    private void documentBooks200(Operation operation, ApiResponses responses) {
        Schema<?> bookView = new Schema<>().$ref("#/components/schemas/BookView");
        Schema<?> legacyArray = new ArraySchema().items(bookView);
        Schema<?> pageEnvelope = new Schema<>().$ref("#/components/schemas/BookPage");
        Schema<?> oneOf = new Schema<>()
                .description("未传 page 且未传 size：BookView[] 旧数组（兼容既有前端）；传了 page 或 size 任一：BookPage 分页信封。")
                .oneOf(List.of(legacyArray, pageEnvelope));
        responses.addApiResponse("200", new ApiResponse()
                .description("查询成功。不带 page/size 返回 JSON 数组 BookView[]（旧契约）；带 page 或 size 返回 "
                        + "{items,page,size,total,totalPages} 分页信封。条目字段两种形态完全一致。")
                .content(new Content().addMediaType("application/json", new MediaType().schema(oneOf))));
        operation.setResponses(responses);
    }

    private void documentBooksQueryParameters(String path, Operation operation) {
        if (!"/api/books".equals(path) || operation.getParameters() == null) {
            return;
        }
        Map<String, String> docs = new LinkedHashMap<>();
        docs.put("page", "页码，从 1 开始。只要传入 page 或 size 任一参数就进入分页模式；只传 size 时 page 默认 1；"
                + "非整数、<1 或 int 溢出返回 400（fields.page）。不传 page 且不传 size 时返回旧数组。");
        docs.put("size", "每页条数。只传 page 时缺省 20；合法范围 1–100；0、负数、>100、小数、非数字或溢出返回 400（fields.size）。");
        docs.put("q", "前缀搜索关键词（大小写不敏感）：标题、作者或拼音排序键以 q 开头即命中（如 q=三 命中“三体”，q=santi 命中“三体”，"
                + "q=liu 命中作者 Liu）；% 与 _ 按字面量处理。去除首尾空白后最长 40 字符，超出返回 400（fields.q）。"
                + "仅分页模式下生效；与 status 之间是 AND。40 字符是固定安全/性能上限，不随 q 的可调配置变化。");
        docs.put("query", "旧版搜索参数（保持兼容）：按空白分词、多词 AND，每个词需在标题/作者/分类/笔记之一中以包含方式出现。"
                + "去除首尾空白后最多 40 字符、8 个词，超出返回 400（fields.query）。分页模式下仅当未传 q（或 q 为空白）时生效；"
                + "q 与 query 同时出现时以 q 为准。");
        docs.put("status", "状态筛选：want（想读）| reading（在读）| read（已读）；空串或缺省表示不筛选；其他值返回 400（fields.status）。");
        docs.put("sort", "排序白名单（绝不拼接用户输入）：recent（默认）按 added_at 倒序、id 倒序；title 按拼音排序键 title_sort 升序、"
                + "再按 added_at 倒序、id 倒序（中文书名以拼音字母序统一口径，同音不同字再按加入时间）；rating 按评分降序、未评分（null）统一排最后、"
                + "同分按 added_at 倒序、id 倒序。其他值返回 400（fields.sort）。旧数组模式与分页模式口径一致，均在 SQL 中完成排序。");
        for (Parameter parameter : operation.getParameters()) {
            if ("query".equals(parameter.getIn()) && docs.containsKey(parameter.getName())) {
                parameter.setDescription(docs.get(parameter.getName()));
            }
        }
    }

    private static void addError(ApiResponses responses, String status, String description, String schemaRef) {
        ApiResponse existing = responses.get(status);
        if (existing == null) {
            responses.addApiResponse(status, new ApiResponse()
                    .description(description)
                    .content(new Content().addMediaType("application/json",
                            new MediaType().schema(new Schema<>().$ref(schemaRef)))));
        }
    }

    private static void describeSchema(Schema<?> schema, String description) {
        if (schema != null) {
            schema.setDescription(description);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void describeProperty(Schema<?> schema, String property, String description) {
        if (schema == null || schema.getProperties() == null) {
            return;
        }
        Schema propertySchema = (Schema) schema.getProperties().get(property);
        if (propertySchema != null) {
            propertySchema.setDescription(description);
        }
    }

    private static Map<String, String> summaries() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("GET /api/health", "健康检查（公开）");
        map.put("POST /api/auth/register", "注册新账号（默认 reader 角色）并直接登录");
        map.put("POST /api/auth/login", "登录（用户名 + 密码），签发 Bearer 令牌");
        map.put("GET /api/auth/me", "查询当前登录用户");
        map.put("POST /api/auth/logout", "登出：仅撤销当前请求使用的令牌");
        map.put("POST /api/auth/logout-all", "撤销当前用户的全部令牌并返回撤销数量");
        map.put("GET /api/books", "查询个人书架（旧数组 / 分页信封两种响应形态）");
        map.put("POST /api/books", "新增个人图书");
        map.put("PUT /api/books/{id}", "修改个人图书（部分更新）");
        map.put("DELETE /api/books/{id}", "删除个人图书");
        map.put("GET /api/catalog/books", "馆藏目录列表（需登录）");
        map.put("GET /api/catalog/books/{id}", "馆藏图书详情（需登录）");
        map.put("POST /api/catalog/books", "新增馆藏图书（仅 admin）");
        map.put("PUT /api/catalog/books/{id}", "修改馆藏图书（仅 admin，部分更新）");
        map.put("DELETE /api/catalog/books/{id}", "删除馆藏图书（仅 admin）");
        map.put("GET /api/reader/progress", "我的阅读进度列表");
        map.put("PUT /api/reader/progress/{ebookId}", "保存或更新某本电子书的阅读进度");
        map.put("GET /api/reader/notes", "我的摘录笔记列表");
        map.put("POST /api/reader/notes", "新增摘录笔记");
        map.put("PUT /api/reader/notes/{id}", "修改摘录笔记（部分更新）");
        map.put("DELETE /api/reader/notes/{id}", "删除摘录笔记");
        map.put("GET /api/ebooks", "电子书目录（可匿名；携带令牌时合并个人进度）");
        return map;
    }

    private static Map<String, String> descriptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("GET /api/health", "公开存活检查，不访问敏感数据，不展示组件细节。生产环境探活请使用本接口；"
                + "更详细的健康信息见 /actuator/health（公开，仅聚合状态）。");
        map.put("POST /api/auth/register", "创建账号并直接签发令牌（HTTP 201）。用户名大小写不敏感唯一；密码使用 BCrypt 哈希保存，绝不写入日志。"
                + "新账号角色固定为 reader（不可通过请求指定角色）。每客户端 IP 默认每小时最多 10 次注册请求，超限 429；"
                + "用户名冲突（含大小写变体与并发注册）统一返回同一条 409，不确认该用户名是否已存在。");
        map.put("POST /api/auth/login", "校验用户名（大小写不敏感）与密码，返回令牌与用户信息。失败统一 401 且不区分账号是否存在。"
                + "限流：失败键为（小写用户名, 客户端 IP），15 分钟固定窗口内最多 5 次失败；客户端 IP 另限每 15 分钟最多 60 次请求（含成功）。"
                + "客户端 IP 默认取 remoteAddr，仅当直连对端属于 TRUSTED_PROXIES 时才采信 X-Forwarded-For 中最近的非可信地址。"
                + "第 6 次及锁定期内的任何尝试（包括正确密码）返回 429，含 Retry-After 响应头与 JSON retryAfter（秒，与 retryAfterSeconds 相同）/"
                + "retryAfterSeconds/retryAfterUnit=seconds；成功登录清除登录失败计数键；不同 IP 或不同用户名的失败计数互不影响。"
                + "签发前清理全部过期令牌，且每个用户最多保留 10 个活跃令牌，超出时逐出最旧令牌。");
        map.put("GET /api/auth/me", "返回 id、username、displayName、role。role 为 reader（默认）或 admin（仅 demo 初始账户/运维直接授权）。");
        map.put("POST /api/auth/logout", "成功返回 204 空响应体；只撤销本次请求携带的令牌，该用户其他令牌继续有效。");
        map.put("POST /api/auth/logout-all", "需 Bearer。删除当前用户在服务端保存的全部令牌记录（含本次请求使用的令牌），返回 {\"revoked\": 数量}；"
                + "之后旧令牌访问任何受保护接口立即 401。其他用户的令牌不受影响。幂等意义上第二次调用因令牌已撤销而返回 401。");
        map.put("GET /api/books", "两种响应形态（同一路径，字段/路径与旧前端完全兼容）：① 不带 page 且不带 size：返回旧契约的 JSON 数组 BookView[]"
                + "（全部条目，无分页）；② 带 page 或 size 任一参数：返回分页信封 {\"items\":BookView[],\"page\":int,\"size\":int,\"total\":long,"
                + "\"totalPages\":int}。分页模式下 total 由 SQL COUNT(*) 得出，数据由 LIMIT/OFFSET 取得；q 为前缀搜索（标题/作者/拼音排序键开头，"
                + "大小写不敏感），status 为状态筛选，sort 为白名单排序，全部在 SQL 中过滤/排序/计数，不再整表读入内存用 Collator 排序。"
                + "条目字段（id/title/author/category/status/rating/palette/note/addedAt）在数组与信封 items 中完全一致。"
                + "旧 query 最多 40 字符、8 个词。非法参数返回 400 JSON（fields.page / fields.size / fields.q / fields.query / fields.sort / fields.status）。"
                + "BookView 末尾新增整数 version 字段，旧客户端可忽略。");
        map.put("POST /api/books", "需登录（reader/admin 都可写自己的书架）。返回 201 与新条目（含 version）；评分仅对 status=read 有意义，其他状态强制为 null。"
                + "每用户默认最多 1000 本，超限返回 409。");
        map.put("PUT /api/books/{id}", "仅部分更新请求体中出现的字段；addedAt 永不改变；版本在成功变更后递增，空更新不递增；改为非 read 状态时评分自动清空；"
                + "标题/作者/状态/评分/配色变化后同步刷新排序键。只能操作自己的条目，他人或不存在统一 404。"
                + "响应带 ETag: \"N\"；可选 If-Match 头须为带引号的当前 version，不一致返回 412，不带则保持兼容的最后写入生效。");
        map.put("DELETE /api/books/{id}", "仅能删除自己的条目；成功返回 204 空响应体；他人或不存在返回 404。");
        map.put("GET /api/catalog/books", "需登录（reader 与 admin 都可读）；按 id 升序返回全部馆藏图书。");
        map.put("GET /api/catalog/books/{id}", "需登录；不存在返回 404。");
        map.put("POST /api/catalog/books", "仅 admin（ROLE_ADMIN，来自 users.role=admin）。普通 reader 已登录时返回 403 {\"error\":\"没有访问该资源的权限\"}；"
                + "未登录返回 401。成功返回 201。");
        map.put("PUT /api/catalog/books/{id}", "仅 admin；普通 reader 返回 403，未登录 401；请求体只包含需要修改的字段（部分更新）；不存在返回 404。");
        map.put("DELETE /api/catalog/books/{id}", "仅 admin；普通 reader 返回 403，未登录 401；成功返回 204；不存在返回 404。");
        map.put("GET /api/reader/progress", "返回当前用户在各电子书上的阅读进度（ebookId、location、percentage、updatedAt）。");
        map.put("PUT /api/reader/progress/{ebookId}", "按 ebookId 幂等 upsert；ebookId 必须属于电子书目录。");
        map.put("GET /api/reader/notes", "返回当前用户的摘录笔记；可选 ebookId 过滤。");
        map.put("POST /api/reader/notes", "新增摘录笔记，返回 201；每用户默认最多 5000 条，超限返回 409。");
        map.put("PUT /api/reader/notes/{id}", "部分更新当前用户自己的笔记；他人或不存在返回 404。");
        map.put("DELETE /api/reader/notes/{id}", "删除当前用户自己的笔记，成功返回 204。");
        map.put("GET /api/ebooks", "可匿名访问；携带有效 Bearer 时每本电子书附带当前用户的 progress（无进度为 null）。");
        return map;
    }

    private static Map<String, String> tags() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("/api/health", "系统");
        map.put("/api/auth/register", "认证");
        map.put("/api/auth/login", "认证");
        map.put("/api/auth/me", "认证");
        map.put("/api/auth/logout", "认证");
        map.put("/api/auth/logout-all", "认证");
        map.put("/api/books", "个人书架");
        map.put("/api/catalog/books", "馆藏目录");
        map.put("/api/reader/progress", "阅读进度与笔记");
        map.put("/api/reader/notes", "阅读进度与笔记");
        map.put("/api/ebooks", "电子书");
        return map;
    }
}
