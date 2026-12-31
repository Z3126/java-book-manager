# ADR 0001：数据访问直接使用 JDBC / JdbcTemplate，不引入 JPA

- 状态：已采纳
- 日期：2026-12-31

## 背景

本项目是一个小型图书管理与个人阅读工作台：表结构简单（用户、令牌、馆藏、书架、笔记、进度等），查询以单表为主，核心需求包括：

- 显式 SQL 分页、筛选、前缀搜索与总数统计（`GET /api/books`）；
- 可预测的中文标题排序键（`title_sort`）与索引利用；
- 与 H2（MODE=MySQL）、MariaDB、MySQL 的兼容；
- 轻量启动与可测试性（测试直接跑内存 H2）。

## 决策

直接使用 Spring JDBC（`JdbcTemplate` / `NamedParameterJdbcTemplate`）与手写 SQL，不引入 JPA/Hibernate 或其他 ORM。表结构由 Flyway SQL 迁移维护，Java 侧用清晰的 DTO/RowMapper 映射，SQL 集中在 DAO/Service 层。

## 被否定的方案

- **Spring Data JPA**：对简单 CRUD 样板更少，但本项目查询需要精确控制分页、前缀 `LIKE 'q%'`、索引排序与方言差异（H2/MySQL/MariaDB）；派生查询或 JPQL 最终仍需 `nativeQuery`，反而多一层抽象与 N+1、懒加载、事务边界等隐性行为。
- **MyBatis**：SQL 可控，但引入 XML/注解映射与额外依赖；在当前查询规模下 `JdbcTemplate` 已足够且更透明。
- **JOOQ**：类型安全与编译期 SQL 校验有吸引力，但代码生成链路与插件会增加构建复杂度，收益不足以抵消维护成本。

## 影响

- 正面：SQL 完全可见，索引与执行计划容易核对；启动快、依赖少；H2/MariaDB/MySQL 的兼容性可直接通过迁移脚本和集成测试验证。
- 负面：需要手写 RowMapper 与 CRUD SQL；没有自动脏检查与实体关系映射，字段变更时需同步迁移脚本、DAO 与 DTO。
- 约束：所有分页/排序/搜索都必须在 SQL 层下推，禁止先查全表再在内存排序；排序字段走白名单映射，避免拼接注入。
