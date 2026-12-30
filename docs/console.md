# 旧控制台程序

课程设计阶段的入口是 `com.github.z3126.library.Main`，调用链为 `Main → LibraryConsole → BookValidator → BookDaoImpl`，通过 JDBC 直连 MySQL，不依赖 Spring 容器。它和 REST 服务共用同一套 Maven 依赖，`target/book-manager.jar` 打包的是 REST 服务，不是控制台。

控制台直接操作 `books` 表，运行前表必须存在：可以用 `sql/schema.sql` 与 `sql/seed.sql` 在 `library_db` 中建库，也可以指向 REST 服务创建的同一个 `books` 表（`books` 表在两边的字段一致）。

## 运行

在项目根目录编译并导出依赖 classpath：

```powershell
mvn -q compile dependency:build-classpath "-Dmdep.outputFile=target/cp.txt"
$cp = "target\classes;" + (Get-Content -Raw target\cp.txt)
```

连接 MySQL / MariaDB 的 `library_db`（先导入 `sql/schema.sql` 与 `sql/seed.sql`）：

```powershell
$env:DB_URL = "jdbc:mysql://127.0.0.1:3306/library_db?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true"
$env:DB_USERNAME = "root"
$env:DB_PASSWORD = "你的数据库密码"
"2`n0`n" | java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp $cp com.github.z3126.library.Main
```

用内存 H2 临时体验（自行建表，不依赖外部数据库）：

```powershell
$env:DB_URL = "jdbc:h2:mem:console_demo;MODE=MySQL;DB_CLOSE_DELAY=-1;INIT=CREATE TABLE IF NOT EXISTS books(id BIGINT AUTO_INCREMENT PRIMARY KEY,title VARCHAR(100) NOT NULL,author VARCHAR(60) NOT NULL,category VARCHAR(30) NOT NULL,isbn VARCHAR(20) NULL,price DECIMAL(8,2) NOT NULL,stock INT NOT NULL)"
$env:DB_USERNAME = "sa"; $env:DB_PASSWORD = ""
"2`n0`n" | java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp $cp com.github.z3126.library.Main
```

- 交互运行时去掉前面的 `"2`n0`n" |` 管道，按菜单输入：`1` 录入、`2` 查看全部、`3` 查询、`4` 修改、`5` 删除、`0` 退出。
- bash / macOS / Linux 下 classpath 分隔符改为 `:`：`CP="target/classes:$(cat target/cp.txt)"`。
- Windows 传统控制台出现中文乱码时，先执行 `chcp 65001` 并使用 UTF-8 终端。

## 连接配置

优先级：JVM 参数（`-Ddb.url`、`-Ddb.username`、`-Ddb.password`、`-Ddb.config`）> 环境变量（`DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`DB_CONFIG`）> 项目根目录的 `db.properties` > 默认值（`jdbc:mysql://localhost:3306/library_db`，用户 `root`，空密码）。

可从 `db.properties.example` 复制出 `db.properties` 填写。`db.properties` 已被 `.gitignore` 忽略，不要提交。

## 菜单行为

- 录入：书名、作者、分类、ISBN（可带连字符，可留空）、价格、库存；ISBN 在数据库中有唯一约束，重复录入给出提示并返回菜单。
- 查看全部：按编号升序。
- 查询：按书名、作者、分类或 ISBN 模糊匹配。
- 修改：逐项输入，直接回车保留原值。
- 删除：确认后删除。
