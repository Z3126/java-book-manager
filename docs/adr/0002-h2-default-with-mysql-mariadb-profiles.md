# ADR 0002：默认 H2（文件库，MODE=MySQL），外部数据库通过 MySQL / MariaDB profile 接入

- 状态：已采纳
- 日期：2026-12-31

## 背景

项目需要同时满足：

- 本地开发者零依赖启动、自动化测试可重复（不依赖本机数据库服务）；
- 生产或共享环境使用真实的 MySQL/MariaDB；
- 同一套迁移脚本（Flyway）与同一套 SQL 在两种环境下都能工作；
- 默认启动不暴露演示账号到外部数据库（安全边界）。

## 决策

- 默认 profile 使用 H2 文件数据库（`jdbc:h2:file:...;MODE=MySQL`），数据落盘持久化；测试使用内存 H2（同样 MODE=MySQL）。
- 提供 `mysql` 与 `mariadb` 两个 profile 连接外部数据库，驱动分别为 `mysql-connector-j` 与 `mariadb-java-client`。
- 表结构只由 Flyway 迁移脚本定义与演进，H2 与 MySQL/MariaDB 共用同一组 SQL（使用两者都支持的语法与类型，如 `VARCHAR`、`BOOLEAN`/`TINYINT` 兼容处理、`CHECK` 约束等）。
- 演示数据通过 `app.demo-data.enabled` 控制：默认 profile 为 `true` 便于体验；`mysql`/`mariadb` profile 为 `false`（可显式覆盖），避免在生产库创建已知口令的演示账号。

## 被否定的方案

- **只支持 MySQL/MariaDB**：本地启动与自动化测试都依赖外部数据库服务，CI 变重、上手门槛高。
- **默认 H2 内存库**：重启即丢数据，不适合作为默认演示的持久化体验；文件库更贴近真实使用。
- **测试使用 Testcontainers 启动真实数据库**：覆盖更真实，但需要 Docker 守护进程与镜像拉取；当前交付环境 Docker daemon 不可用，且测试要快、可离线。因此自动化测试只跑内存 H2，真实 MariaDB 通过打包 JAR 冒烟单独验证。
- **生产只用 H2**：并发、运维生态与稳定性不如 MySQL/MariaDB，不作为生产建议。

## 影响

- 正面：`mvn test` 零外部依赖；开发者 `mvn spring-boot:run` 即可体验；生产通过 profile 切换，SQL 与迁移一致。
- 负面：H2 与 MySQL/MariaDB 存在方言与类型细节差异，迁移脚本需谨慎选型并在真实 MariaDB 上冒烟；MySQL 8 尚未在本机实测（仅 MariaDB 10.11.10 实测）。
- 约束：任何新迁移必须同时通过 H2 集成测试与真实 MariaDB 冒烟；演示数据关闭时注册等正常流程必须不受影响（有专门测试）。
