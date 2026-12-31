#!/usr/bin/env node
/**
 * 生成 docs/openapi.json：启动打包好的 JAR（临时端口 + 临时 H2 文件库 + 关闭 demo 数据），
 * 读取 /v3/api-docs，按键名递归排序后以 2 空格缩进、UTF-8、LF 换行写出，最后停止进程并清理临时库。
 *
 * 用法（在仓库根目录）：
 *   mvn -B -DskipTests package
 *   node scripts/export-openapi.mjs                 # 默认 target/book-manager.jar -> docs/openapi.json
 *   node scripts/export-openapi.mjs --port 18090 --jar target/book-manager.jar --out docs/openapi.json
 *
 * 仅依赖 Node 18+ 内置模块（node:child_process / node:fs / fetch）。可用环境变量 JAVA_HOME 指定 JDK。
 */
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import net from "node:net";
import process from "node:process";

function parseArgs(argv) {
  const args = { jar: "target/book-manager.jar", out: "docs/openapi.json", port: 18090, timeoutMs: 120000 };
  for (let i = 0; i < argv.length; i++) {
    const key = argv[i];
    const next = argv[i + 1];
    if (key === "--jar" && next) { args.jar = next; i++; }
    else if (key === "--out" && next) { args.out = next; i++; }
    else if (key === "--port" && next) { args.port = Number(next); i++; }
    else if (key === "--timeout" && next) { args.timeoutMs = Number(next); i++; }
    else if (key === "--help" || key === "-h") { console.log("用法: node scripts/export-openapi.mjs [--jar <path>] [--out <path>] [--port <n>] [--timeout <ms>]"); process.exit(0); }
    else { console.error(`未知参数: ${key}`); process.exit(2); }
  }
  if (!Number.isInteger(args.port) || args.port < 1 || args.port > 65535) { console.error("--port 非法"); process.exit(2); }
  return args;
}

/** 递归按键名字典序排序对象；数组保持原顺序（数组顺序在 OpenAPI 中有语义，例如 oneOf、parameters）。 */
export function canonicalize(value) {
  if (Array.isArray(value)) return value.map(canonicalize);
  if (value !== null && typeof value === "object") {
    const out = {};
    for (const key of Object.keys(value).sort()) out[key] = canonicalize(value[key]);
    return out;
  }
  return value;
}

function portFree(port) {
  return new Promise((resolve) => {
    const server = net.createServer();
    server.once("error", () => resolve(false));
    server.once("listening", () => server.close(() => resolve(true)));
    server.listen(port, "127.0.0.1");
  });
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const jar = path.resolve(args.jar);
  if (!existsSync(jar)) {
    console.error(`找不到 JAR：${jar}\n请先执行 mvn -B -DskipTests package`);
    process.exit(1);
  }
  if (!(await portFree(args.port))) {
    console.error(`端口 ${args.port} 已被占用，请换一个 --port`);
    process.exit(1);
  }

  const dbDir = path.join(tmpdir(), `reading-workspace-openapi-${process.pid}-${Date.now()}`);
  mkdirSync(dbDir, { recursive: true });
  const dbUrl = `jdbc:h2:file:${path.join(dbDir, "openapi-export").replace(/\\/g, "/")};MODE=MySQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH`;
  const javaBin = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, "bin", process.platform === "win32" ? "java.exe" : "java") : "java";

  const logs = [];
  const child = spawn(javaBin, [
    "-jar", jar,
    `--server.port=${args.port}`,
    `--spring.datasource.url=${dbUrl}`,
    "--app.demo-data.enabled=false",
  ], { stdio: ["ignore", "pipe", "pipe"], windowsHide: true });
  child.stdout.on("data", (chunk) => logs.push(chunk.toString("utf8")));
  child.stderr.on("data", (chunk) => logs.push(chunk.toString("utf8")));
  let exited = false;
  child.on("exit", () => { exited = true; });

  const baseUrl = `http://127.0.0.1:${args.port}`;
  const deadline = Date.now() + args.timeoutMs;
  let spec = null;
  try {
    while (Date.now() < deadline) {
      if (exited) throw new Error("应用进程提前退出");
      try {
        const response = await fetch(`${baseUrl}/v3/api-docs`, { headers: { Accept: "application/json" } });
        if (response.ok) {
          spec = await response.json();
          break;
        }
      } catch { /* 尚未就绪，继续等待 */ }
      await sleep(500);
    }
    if (!spec) throw new Error(`等待 ${args.timeoutMs}ms 后仍无法读取 /v3/api-docs`);
  } catch (error) {
    console.error(`导出失败：${error.message}`);
    console.error("---- 应用日志末尾 ----");
    console.error(logs.join("").split(/\r?\n/).slice(-40).join("\n"));
    child.kill();
    rmSync(dbDir, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
    process.exit(1);
  }

  // 明确停掉本次启动的应用进程（应用直接由本脚本 spawn，无 shell 中间层）
  child.kill();
  await Promise.race([
    new Promise((resolve) => child.once("exit", resolve)),
    sleep(10000).then(() => { try { child.kill("SIGKILL"); } catch { /* ignore */ } }),
  ]);
  await sleep(300);
  for (let attempt = 0; attempt < 10; attempt++) {
    try { rmSync(dbDir, { recursive: true, force: true }); break; } catch { await sleep(300); }
  }

  const normalized = canonicalize(spec);
  const outPath = path.resolve(args.out);
  mkdirSync(path.dirname(outPath), { recursive: true });
  writeFileSync(outPath, JSON.stringify(normalized, null, 2) + "\n", "utf8");
  const paths = Object.keys(normalized.paths || {}).length;
  const schemas = Object.keys((normalized.components && normalized.components.schemas) || {}).length;
  console.log(`已写出 ${path.relative(process.cwd(), outPath)}：openapi=${normalized.openapi}, paths=${paths}, schemas=${schemas}, title=${normalized.info && normalized.info.title} ${normalized.info && normalized.info.version}`);
}

main().catch((error) => { console.error(error); process.exit(1); });
