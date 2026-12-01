# 数据库初始化

MySQL 的业务表由 Java 启动时执行 [Flyway 迁移](../backend-java/src/main/resources/db/migration)。应用使用独立的业务账号。MySQL 镜像负责创建数据库和账号。

PostgreSQL 镜像在创建数据卷时启用 `vector` 扩展并创建非超级用户的 Agent 角色。Agent 启动时初始化 LangGraph Checkpointer 与本应用的持久化结构。已经存在的数据卷需由具有权限的数据库账号启用 `vector` 扩展，并给应用角色授予 `public` 架构的 `USAGE` 和 `CREATE` 权限。

业务库只向 Java 服务提供凭证。Agent 的 PostgreSQL 保存会话执行状态和向量知识库，售后、库存和工单的最终业务状态保存在 MySQL。
