#!/usr/bin/env node
/**
 * 从 docs/openapi.json 生成 docs/API.md（docs/API.md 不再手写）。
 * 输出是确定性的（不写入时间戳）：同一份 spec 总是生成完全相同的 Markdown。
 *
 * 用法（在仓库根目录）：
 *   node scripts/generate-api-docs.mjs                 # docs/openapi.json -> docs/API.md
 *   node scripts/generate-api-docs.mjs --in docs/openapi.json --out docs/API.md
 *
 * 只依赖 Node 18+ 内置模块。
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import process from "node:process";

function parseArgs(argv) {
  const args = { in: "docs/openapi.json", out: "docs/API.md" };
  for (let i = 0; i < argv.length; i++) {
    const key = argv[i];
    const next = argv[i + 1];
    if ((key === "--in" || key === "--out") && next) { args[key.slice(2)] = next; i++; }
    else if (key === "--help" || key === "-h") { console.log("用法: node scripts/generate-api-docs.mjs [--in docs/openapi.json] [--out docs/API.md]"); process.exit(0); }
    else { console.error(`未知参数: ${key}`); process.exit(2); }
  }
  return args;
}

const HTTP_METHODS = ["get", "post", "put", "patch", "delete", "head", "options"];
/** 状态码的通用中文提示；具体说明优先取 spec 中该响应的 description。 */
const STATUS_HINTS = {
  "200": "成功", "201": "已创建", "204": "成功，无响应体", "400": "请求错误（参数/字段校验失败）",
  "401": "未登录、令牌无效/过期/已撤销，或登录凭据错误", "403": "已登录但无权限（角色不足）", "404": "资源不存在（或不属于当前用户）",
  "405": "方法不允许", "409": "冲突", "429": "请求过多（限流，含 Retry-After）", "500": "服务器内部错误",
};

function esc(text) {
  return String(text ?? "").replace(/\|/g, "\\|").replace(/\r?\n/g, " ");
}

function table(headers, rows) {
  const lines = [`| ${headers.join(" | ")} |`, `| ${headers.map(() => "---").join(" | ")} |`];
  for (const row of rows) lines.push(`| ${row.join(" | ")} |`);
  return lines.join("\n") + "\n";
}

function anchor(name) {
  return "#" + String(name).toLowerCase().replace(/[^a-z0-9\u4e00-\u9fa5-]+/g, "");
}

function refName(ref) {
  return String(ref || "").split("/").pop();
}

/** 合并 allOf 后的属性表（只处理常见情形：$ref 与内联 object）。 */
function flatten(schema, schemas, depth = 0) {
  if (!schema || depth > 6) return { properties: {}, required: new Set(), schema: schema || {} };
  if (schema.$ref) {
    const resolved = schemas[refName(schema.$ref)];
    const inner = flatten(resolved, schemas, depth + 1);
    return { properties: { ...inner.properties }, required: new Set(inner.required), schema: resolved || {} };
  }
  if (schema.allOf) {
    const merged = { properties: {}, required: new Set() };
    for (const part of schema.allOf) {
      const inner = flatten(part, schemas, depth + 1);
      Object.assign(merged.properties, inner.properties);
      for (const r of inner.required) merged.required.add(r);
    }
    return merged;
  }
  return {
    properties: schema.properties || {},
    required: new Set(schema.required || []),
    schema,
  };
}

function typeLabel(schema, schemas, depth = 0) {
  if (!schema) return "—";
  if (schema.$ref) return refName(schema.$ref);
  if (schema.oneOf) return "oneOf: " + schema.oneOf.map((s) => typeLabel(s, schemas, depth + 1)).join(" 或 ");
  if (schema.anyOf) return "anyOf: " + schema.anyOf.map((s) => typeLabel(s, schemas, depth + 1)).join(" 或 ");
  if (schema.allOf) return schema.allOf.map((s) => typeLabel(s, schemas, depth + 1)).join(" + ");
  const type = schema.type;
  if (type === "array") return typeLabel(schema.items, schemas, depth + 1) + "[]";
  if (Array.isArray(type)) return type.join(" | ");
  if (type === "integer" || type === "number") {
    let label = type === "integer" ? "integer" : "number";
    if (schema.format) label += `(${schema.format})`;
    return label;
  }
  if (type === "string" && schema.enum) return `string(枚举: ${schema.enum.join(", ")})`;
  if (type === "string" && schema.format) return `string(${schema.format})`;
  if (type) return type;
  if (schema.properties) return "object";
  if (schema.additionalProperties) return "object(自由键值)";
  return "object";
}

function schemaLink(schema) {
  if (schema && schema.$ref) {
    const name = refName(schema.$ref);
    return `[${name}](${anchor(name)})`;
  }
  return null;
}

/** 响应体/请求体的一句话描述。 */
function bodyLabel(media, schemas) {
  const schema = media && media.schema;
  if (!schema) return "—";
  if (schema.$ref) return schemaLink(schema);
  if (schema.oneOf) {
    return "oneOf（按请求参数二选一）：" + schema.oneOf.map((s) => schemaLink(s) || typeLabel(s, schemas)).join(" 或 ");
  }
  if (schema.type === "array") {
    const item = schemaLink(schema.items);
    return item ? `${item}[]` : typeLabel(schema, schemas);
  }
  const flat = flatten(schema, schemas);
  if (flat.schema && flat.schema.type === "object" && Object.keys(flat.properties).length > 0) {
    return "内联对象：" + Object.keys(flat.properties).map((p) => `\`${p}\``).join("、");
  }
  if (schema.additionalProperties) return "object（自由键值，见接口说明）";
  return typeLabel(schema, schemas);
}

function renderSchema(section, name, schema, schemas) {
  section.push(`### ${name}\n`);
  if (schema.description) section.push(schema.description + "\n");
  const flat = flatten(schema, schemas);
  const props = Object.entries(flat.properties);
  if (props.length === 0) {
    section.push(`- 类型：${typeLabel(schema, schemas)}\n`);
    return;
  }
  section.push(table(["字段", "类型", "必填", "说明"], props.map(([prop, propSchema]) => {
    const linked = schemaLink(propSchema);
    return [
      `\`${prop}\``,
      linked || esc(typeLabel(propSchema, schemas)),
      flat.required.has(prop) ? "是" : "否",
      esc(propSchema.description || (propSchema.items && propSchema.items.description) || "—"),
    ];
  })));
  section.push("");
}

function main() {
  const args = parseArgs(process.argv.slice(2));
  const inPath = path.resolve(args.in);
  if (!existsSync(inPath)) {
    console.error(`找不到 ${inPath}，请先运行 node scripts/export-openapi.mjs`);
    process.exit(1);
  }
  const spec = JSON.parse(readFileSync(inPath, "utf8"));
  const schemas = (spec.components && spec.components.schemas) || {};
  const securitySchemes = (spec.components && spec.components.securitySchemes) || {};
  const info = spec.info || {};
  const out = [];
  out.push(`# ${info.title || "API"}（v${info.version || "?"}）`);
  out.push("");
  out.push("> 本文件由 `node scripts/generate-api-docs.mjs` 从 [`docs/openapi.json`](openapi.json) 自动生成，请勿手工编辑。");
  out.push("> 更新流程：`mvn -B -DskipTests package && node scripts/export-openapi.mjs && node scripts/generate-api-docs.mjs`。");
  out.push("> `docs/openapi.json` 由打包后的应用真实 `/v3/api-docs` 导出并按键名排序；测试 `OpenApiContractIntegrationTest` 会校验它与实时 `/v3/api-docs` 一致。");
  out.push("");
  out.push(`OpenAPI：\`${spec.openapi}\``);
  out.push("");
  if (info.description) { out.push("## 概览\n"); out.push(info.description + "\n"); }
  if (spec.servers && spec.servers.length) {
    out.push("## 服务器\n");
    out.push(table(["URL", "说明"], spec.servers.map((s) => [`\`${esc(s.url)}\``, esc(s.description || "—")])));
  }

  out.push("## 认证方式\n");
  for (const [name, scheme] of Object.entries(securitySchemes)) {
    out.push(`- **${name}**（\`${scheme.type}\` / \`${scheme.scheme}\`）：${scheme.description || ""}`);
  }
  out.push("");
  out.push("需要认证的接口在请求头携带 `Authorization: Bearer <token>`；令牌由注册（201）或登录（200）返回。标为“公开”的接口无需令牌。");
  out.push("");

  // 目录
  const operations = [];
  const tagOrder = [];
  for (const [route, item] of Object.entries(spec.paths || {})) {
    for (const method of HTTP_METHODS) {
      const op = item[method];
      if (!op) continue;
      const tag = (op.tags && op.tags[0]) || "未分类";
      if (!tagOrder.includes(tag)) tagOrder.push(tag);
      operations.push({ route, method: method.toUpperCase(), op, tag });
    }
  }
  out.push("## 目录\n");
  for (const tag of tagOrder) {
    const ops = operations.filter((o) => o.tag === tag);
    out.push(`- **${tag}**`);
    for (const { route, method, op } of ops) {
      const isPublic = Array.isArray(op.security) && op.security.length === 0;
      out.push(`  - \`${method} ${route}\` — ${esc(op.summary || "")}${isPublic ? "（公开）" : ""}`);
    }
  }
  out.push("");

  // 通用约定（由 spec 推导）
  const statuses = new Set();
  for (const { op } of operations) for (const code of Object.keys(op.responses || {})) statuses.add(code);
  out.push("## 通用约定\n");
  out.push("- 请求/响应体编码：`application/json;charset=UTF-8`（无响应体的 204 除外）。");
  out.push("- 每个响应（含 401/403/429/500）都带有响应头 `X-Request-Id`；请求可携带 `X-Request-Id` 以便贯通链路，"
    + "合法格式 `^[A-Za-z0-9._-]{1,64}$` 时原样回传，否则服务端生成 UUID（非法原值不会回显或写入日志）。");
  out.push("- 错误响应统一为 `ApiError`：`{\"error\": \"中文消息\"}`，字段校验失败时附带 `fields`（键=字段名，值=中文说明）；"
    + "429 限流响应使用 `RateLimitError`（见下）。");
  out.push("- 角色：`reader`（注册默认）与 `admin`（仅 demo 初始账户或运维直接授权）。管理员操作只认服务端角色，不认请求体或请求头中的角色字段。");
  out.push("");
  out.push("### HTTP 状态码\n");
  out.push(table(["状态码", "含义"], [...statuses].sort().map((code) => [`${code}`, esc(STATUS_HINTS[code] || "—")])));
  if (schemas.RateLimitError) {
    out.push("### 限流响应（429）\n");
    renderSchema(out, "RateLimitError", schemas.RateLimitError, schemas);
  }
  if (schemas.ApiError) {
    out.push("### 错误响应（ApiError）\n");
    renderSchema(out, "ApiError", schemas.ApiError, schemas);
  }

  // 接口详情（按 tag 分组，tag 顺序为首次出现顺序，其内按路径字典序 + 方法顺序）
  out.push("## 接口详情\n");
  for (const tag of tagOrder) {
    out.push(`### ${tag}\n`);
    const ops = operations.filter((o) => o.tag === tag)
      .sort((a, b) => a.route.localeCompare(b.route) || HTTP_METHODS.indexOf(a.method.toLowerCase()) - HTTP_METHODS.indexOf(b.method.toLowerCase()));
    for (const { route, method, op } of ops) {
      const isPublic = Array.isArray(op.security) && op.security.length === 0;
      out.push(`#### \`${method} ${route}\` — ${esc(op.summary || "")}\n`);
      out.push(`- 认证：${isPublic ? "公开（无需 Bearer）" : "需要 `Authorization: Bearer <token>`"}`);
      out.push(`- 标签：${tag}`);
      out.push("");
      if (op.description) out.push(op.description + "\n");
      const params = op.parameters || [];
      if (params.length) {
        out.push("**参数**\n");
        out.push(table(["名称", "位置", "必填", "类型", "说明"], params.map((p) => {
          const schema = p.schema || {};
          let type = typeLabel(schema, schemas);
          if (schema.default !== undefined) type += `，默认 \`${schema.default}\``;
          if (schema.pattern) type += `，格式 \`${schema.pattern}\``;
          return [`\`${p.name}\``, p.in, p.required ? "是" : "否", esc(type), esc(p.description || "—")];
        })));
      }
      if (op.requestBody) {
        const content = op.requestBody.content || {};
        const media = content["application/json"] || Object.values(content)[0];
        out.push(`**请求体**（${op.requestBody.required ? "必填" : "可选"}）：${bodyLabel(media, schemas)}\n`);
        if (media && media.schema) {
          const flat = flatten(media.schema, schemas);
          const entries = Object.entries(flat.properties);
          if (entries.length) {
            out.push(table(["字段", "类型", "必填", "说明"], entries.map(([prop, propSchema]) => [
              `\`${prop}\``,
              schemaLink(propSchema) || esc(typeLabel(propSchema, schemas)),
              flat.required.has(prop) ? "是" : "否",
              esc(propSchema.description || "—"),
            ])));
          } else if (media.schema.$ref && schemas[refName(media.schema.$ref)] && schemas[refName(media.schema.$ref)].description) {
            out.push(schemas[refName(media.schema.$ref)].description + "\n");
          }
        }
      }
      out.push("**响应**\n");
      out.push(table(["状态码", "说明", "响应体"], Object.entries(op.responses || {}).sort(([a], [b]) => a.localeCompare(b)).map(([code, resp]) => {
        const content = resp.content || {};
        const media = content["application/json"] || Object.values(content)[0];
        return [`${code}`, esc(resp.description || ""), media ? bodyLabel(media, schemas) : "—"];
      })));
      // oneOf 说明（书架接口）
      for (const [code, resp] of Object.entries(op.responses || {})) {
        const content = resp.content || {};
        const media = content["application/json"] || Object.values(content)[0];
        const schema = media && media.schema;
        if (schema && schema.oneOf) {
          out.push(`响应 \`${code}\` 的可能形态（\`oneOf\`，由是否传 page/size 决定）：\n`);
          for (const part of schema.oneOf) {
            out.push(`- ${schemaLink(part) || typeLabel(part, schemas)}${part.description ? `：${esc(part.description)}` : ""}`);
          }
          out.push("");
        }
      }
    }
  }

  // 数据结构
  out.push("## 数据结构\n");
  out.push("> 以下字段表来自 `docs/openapi.json` 的 `components.schemas`（键按字典序）；“必填”指服务端响应中总是出现或请求中必须提供。\n");
  for (const name of Object.keys(schemas).sort()) {
    if (name === "ApiError" || name === "RateLimitError") continue; // 已在“通用约定”中说明
    renderSchema(out, name, schemas[name], schemas);
  }

  const outPath = path.resolve(args.out);
  mkdirSync(path.dirname(outPath), { recursive: true });
  writeFileSync(outPath, out.join("\n").replace(/\n{3,}/g, "\n\n").trimEnd() + "\n", "utf8");
  console.log(`已生成 ${path.relative(process.cwd(), outPath)}：${operations.length} 个操作，${Object.keys(schemas).length} 个数据结构`);
}

main();
