# SmartShop AI 架构

```mermaid
flowchart LR
    Browser[Vue 3 商城与客服台] -->|同源 REST / SSE| Java[Spring Boot 业务 API 与 AI 网关]
    Java -->|Flyway 与事务| MySQL[(MySQL 商城数据)]
    Java -->|限流| Redis[(Redis)]
    Java -->|认证上下文与 SSE| Agent[FastAPI Agent Harness]
    Agent -->|受控工具请求| Java
    Agent -->|会话 Checkpoint 与向量检索| Postgres[(PostgreSQL / pgvector)]
    Agent -->|可配置模型| Model[模型 API 或 Fake 模式]
```

## 服务与数据所有权

| 模块 | 数据与职责 |
| --- | --- |
| Java | JWT 登录和角色、商品 SPU/SKU、价格与库存、订单、物流、售后、工单、审计和最终写入审批 |
| Python | LangGraph 流程、工具策略、模型适配、检索切片、执行上下文、待确认状态和运行追踪 |
| Vue | 商品浏览、订单与物流、AI 会话、售后确认和工单操作 |

Java 使用 MyBatis 与 Flyway。MySQL 存储权威业务状态，H2 的 MySQL 兼容模式用于本地快速测试。PostgreSQL 存储 Agent 的执行记录和检索向量，SQLite 可用于本地验证工作流。两类服务的数据库与凭证在 Compose 内隔离。

### Java 后端分层

| 目录 | 职责 |
| --- | --- |
| `controller` | 声明路由、校验请求和封装 HTTP 或 SSE 响应 |
| `service`、`service/impl` | 定义业务接口，在实现类中校验权限、管理事务、执行状态流转和幂等处理 |
| `mapper`、`src/main/resources/mapper` | 执行数据库查询与更新。单表 CRUD 写在 Mapper 注解中，联表、动态筛选和按业务范围锁定的查询写入对应 XML |

例如，顾客查询商品时，`BusinessController` 调用 `CatalogService`，`CatalogServiceImpl` 规范化筛选条件并调用 `CatalogMapper`。商品、SKU 和库存的联表及动态条件由 `CatalogMapper.xml` 执行。售后写入的事务由 `ReturnServiceImpl` 管理，退货记录、状态历史和幂等记录在同一事务中提交。

Spring Security 负责 JWT 验签、过期检查和路由权限。受保护的 Controller 或方法使用 `@RequireActiveAccount`，由 AOP 切面在执行业务前查询数据库，确认账号仍然启用、角色与令牌一致。切面把用户存入请求作用域的 `RequestAccount`，订单、售后和工单接口可直接取得它进行归属校验。Agent 回调先检查服务凭证，再复核账号，退货确认签名由退货入口在写入前验证。Agent 网关在启动 SSE 之前取得用户，同时保留原始 JWT 供转发。

## 业务边界

下架和缺货限制、结构化预算过滤由商品服务执行。Agent 每次使用实时查询结果进行价格、库存和配送答复。订单与物流查询依据 JWT 主体校验归属。售后校验、状态更新、状态历史和幂等约束由 Java 在事务中处理。工单可由 AI 整理摘要与建议，客服通过工单状态和处理记录继续跟进。

| 对象 | 允许状态流转 |
| --- | --- |
| 订单 | `PAID → SHIPPED → DELIVERED`，或 `PAID → CANCELLED` |
| 售后 | `REQUESTED → APPROVED → RECEIVED → REFUNDED`，或 `REQUESTED → REJECTED` |
| 工单 | `OPEN → IN_PROGRESS → RESOLVED → CLOSED`，也可从 `RESOLVED` 退回 `IN_PROGRESS` |

### 退货确认

```mermaid
sequenceDiagram
    participant User as 顾客
    participant Java as Java 网关和售后服务
    participant Agent as LangGraph Harness
    participant DB as 业务库

    User->>Java: 发送退货请求
    Java->>Agent: 转发可信身份和消息
    Agent->>Java: 查询订单明细及售后资格
    Java->>DB: 查询订单归属与售后规则
    Java-->>Agent: 资格结果
    Agent-->>User: SSE approval_required，暂停并持久化
    User->>Java: 确认指定申请
    Java->>Agent: 绑定原会话的确认请求
    Agent->>Java: 确认凭证、有效期和幂等标识
    Java->>DB: 事务内复查资格、创建申请并写入历史
    Java-->>Agent: 售后申请结果
    Agent-->>User: SSE done 与申请状态
```

## 网络与异常

生产开发栈通过 Nginx 发布本机端口，SSE 保持代理缓冲关闭。业务库和向量库在独立内部 Docker 网络中。Agent 使用服务凭证与转发的用户 JWT 调用 Java，再由 Java 校验用户权限。内部 API 的请求和写操作使用不同控制，内部调用凭证本身不能代替用户确认。

入口生成或接收关联 ID，并在 Java 网关、Python 运行和 Java 工具调用之间传播。浏览器断开 SSE 后可以用会话读取接口同步已保存的对话和待确认状态。对已确认的业务提交，数据库幂等键将重试与先前结果关联。配置 OpenTelemetry OTLP HTTP traces endpoint 后可发送 Agent span 到 collector 或 Langfuse。

参考：[Spring Boot 3.5 系统要求](https://docs.spring.io/spring-boot/3.5/system-requirements.html)、[Compose 健康依赖](https://docs.docker.com/compose/how-tos/startup-order)、[pgvector](https://github.com/pgvector/pgvector)。
