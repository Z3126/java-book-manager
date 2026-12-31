# ADR 0003：Flyway 版本化迁移作为唯一的表结构演进路径

- 状态：已采纳
- 日期：2026-12-31

## 背景

整改前运行时通过 `spring.sql.init` 执行 `schema.sql` 建表，存在以下问题：

- 无版本历史，结构变更无法审计与回滚定位；
- 无法对已存在的旧数据库增量升级（例如新增 `users.role`、登录失败表、书架排序键）；
- 运行时自动建表与测试/手工 SQL 容易漂移。

## 决策

- 引入 Flyway（`flyway-core` + `flyway-mysql`，版本由 Spring Boot 3.4.4 BOM 管理），关闭 `spring.sql.init` 的运行时建表。
- 迁移文件位于 `src/main/resources/db/migration/`：
  - `V1__baseline.sql`：原 `schema.sql` 基线（已存在的表结构）；
  - `V2__roles_indexes_login_attempts.sql`：`users.role`（默认 `reader` + CHECK）、`login_attempts` 表、以及标题/作者/排序相关索引；
  - `V3__reader_books_title_sort.sql`：书架标题排序键列与索引。
- 兼容已有旧 H2 库：配置 `baseline-on-migrate`，旧库（非空且无迁移历史）以基线方式接入后再执行后续版本；旧 `sql/schema.sql` 仅保留为历史参考/迁移说明。
- 启动后 `TitleSortBackfill` 对历史书架数据回填排序键，保证旧数据在排序新逻辑下可用。

## 被否定的方案

- **继续使用 `schema.sql` + 手工改库**：没有版本记录，旧库升级不可重复，测试也无法验证旧库路径。
- **Liquibase**：功能足够，但 XML/YAML changelog 冗长，团队更熟悉纯 SQL；Flyway SQL 迁移对 H2/MySQL/MariaDB 更直观。
- **Hibernate `ddl-auto=update`**：不可控、不可审计，生产禁用；本项目本身不用 JPA。
- **只在启动时执行一次性升级脚本**：不可重复、无校验和、并发启动有竞态；Flyway 自带锁与校验。

## 影响

- 正面：结构变更可审计、可测试；空库 `V1→V2→V3` 与旧库 `baseline→V2→V3` 且数据保留均有自动化测试（`SchemaIntegrationTest`）。
- 负面：迁移脚本一旦发布不可修改（需新增版本）；H2 与 MySQL/MariaDB 语法差异需在两端验证；`CHECK` 约束与 `ALTER TABLE` 写法需按兼容性选择。
- 约束：运行路径中表结构只允许由 Flyway 修改；禁止再通过 `spring.sql.init` 建表。
