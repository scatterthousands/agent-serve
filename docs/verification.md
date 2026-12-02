# SmartShop AI 验证报告

## 本机验收

在 Windows 启动独立的 MySQL 8.0.46、PostgreSQL 17.12 与 pgvector 0.8.7，并使用 JDK 21.0.13.1 和 Python 3.13 运行两个服务。Java 就绪检查和 Agent 的 `/health`、`/ready` 通过，Flyway 在 MySQL 上执行了业务表迁移。Agent 用非超级用户建立 Checkpoint 与向量表。

| 验证 | 结果 | 覆盖 |
| --- | --- | --- |
| Java `mvn test` | JDK 21 上 7 项通过 | 真实 JWT 认证、订单归属、商品预算、签收与物流一致性、审核状态机、客服接管、带 SSE Accept 的 JSON 拒绝、确认签名与幂等 |
| Python `pytest`、Ruff | 14 项通过，1 项跳过，Ruff 通过 | SQLite 与 PostgreSQL 持久化、跨进程恢复、双实例并发确认、审批过期与篡改、写入超时恢复、权限隔离、提示注入拦截、兼容模型适配 |
| Vue 构建与 SSE 解码 | 生产构建通过，3 项解析测试通过 | SSE 帧边界、分段 UTF-8 数据和异常事件 |
| Playwright Chrome | 3 项通过，11.9 秒 | 浏览器从登录到咨询、确认、售后、工单与客服接管，另含管理员工作台和移动布局。后端使用实际 Java/H2 和 Agent/SQLite |
| HTTP/SSE `python tests/e2e.py` | 3 组通过 | 实时价格和库存、RAG 引用、预算和库存约束、物流隔离、待确认退货、跨用户和篡改拦截、重放、工单摘要与客服回复 |
| 实际 Agent 进程重启 | 通过 | 任务书的混合意图提示返回两件符合要求的商品并暂停。重启后从 PostgreSQL 恢复草稿，确认在 MySQL 产生一条申请，重复确认被拒绝 |
| OpenAPI 与 Compose | OpenAPI 3.1 验证和 Compose 官方 JSON Schema 检查通过 | API 文档结构、Compose 配置格式、数据库网络隔离、健康检查与依赖配置 |
| Docker Desktop 与同源 HTTP | Compose 配置、构建和六服务就绪通过 | `docker compose up -d --build --wait` 成功。Nginx 首页返回 HTTP 200，`/api/products?sku=EAR-001` 返回 Java 从 MySQL 读取的价格和库存。Redis 响应 `PONG`，Agent 健康检查通过 |

同一个 `X-Trace-Id` 在 Java 网关请求和内部商品回调日志中出现，并与 Python 工具事件的运行 ID、工具调用 ID 对齐。

| 模拟业务评估维度 | 实测结果 |
| --- | --- |
| 意图识别、工具选择 | 各 10/10 |
| 推荐约束满足、RAG 内容及来源 | 各 2/2 |
| 退货流程成功 | 1/1 |
| 未授权写入拦截 | 4/4 |
| 工单摘要、分类、优先级及回复建议 | 2/2 |
| 首次聊天请求平均延迟 | 14.02 ms |

评估使用 10 条对话样例和模拟 Java 回调，计时包含本机 Agent 请求及模拟工具响应。样本和延迟用于回归验证。

## Java 分层重构复验（2026-12-03）

| 验证 | 结果 |
| --- | --- |
| `mvn -f backend-java/pom.xml clean test` | JDK 21 上 7 项通过。Flyway 与 H2 启动后验证商品筛选、权限、物流写入、售后确认及幂等、工单回复 |
| `python -m pytest -m 'not live_model and not postgres'` | 19 项通过，真实模型和独立 PostgreSQL 专项各 1 项未选中。下方端到端测试使用 Compose 内的 PostgreSQL |
| `npm run build` | Vue 类型检查和生产构建通过 |
| 隔离的 Docker Compose 项目 | 六个服务健康检查通过。使用独立 MySQL 和 PostgreSQL 数据卷及模拟模型 |
| `python tests/e2e.py` | 通过 Nginx 的同源入口运行，3 组通过，覆盖商品和物流查询、SSE 确认、退货幂等及工单接管 |
| MySQL 管理接口补充验证 | 通过。创建商品与 SKU、按特性和库存筛选、修改库存并下架。创建客服、登录、列出客服并停用账号 |

## AOP 账号复核（2026-12-03）

| 验证 | 结果 |
| --- | --- |
| `mvn -f backend-java/pom.xml test` | JDK 21 上 8 项通过。新增测试使用实际签发的 JWT，覆盖账号停用、角色变化、内部凭证优先校验和公开商品访问 |
| `python -m pytest -m 'not live_model and not postgres'` | 19 项通过，真实模型与独立 PostgreSQL 专项各 1 项未选中 |
| `npm run build` | Vue 类型检查和生产构建通过 |
| 隔离 Docker Compose 与 `python tests/e2e.py` | 六个服务健康检查通过。确认 Agent 使用模拟模型后，3 组端到端测试通过，涵盖身份传递、订单归属、SSE 退货确认和工单接管 |

## 可选或待验证项

- 容器烟雾测试覆盖启动就绪及普通 HTTP，容器内的 SSE 流程使用 CI 或专用演示数据库运行 `python tests/e2e.py` 和 README 中的 Playwright 命令复验。
- 首轮自动验收的真实模型测试因缺少 Key 跳过，本次 Compose 烟雾测试只发送本机请求。设置 `AGENT_MODEL_API_KEY` 以及所需的 `AGENT_MODEL_BASE_URL`、`AGENT_MODEL_NAME`，进入 `agent-python` 执行 `python -m pytest -m live_model` 可检查供应商 API。模拟测试覆盖 OpenAI 兼容请求体、Function Calling 输出解析和模型用量记录。
- 可令 `AGENT_TEST_POSTGRES_URL` 指向启用 pgvector 的独立测试库，在 `agent-python` 执行 `python -m pytest -m postgres` 复验数据库恢复。运行 `python -m pytest -s -k evaluation_set` 可生成本地评估结果。
- 未连接 Langfuse 或 OpenTelemetry Collector。可配置 OTLP HTTP traces endpoint 后重做一次商品查询，在目标服务核验 `agent_run` 和 `tool` span。

## 手工验证进程恢复

1. 使用演示顾客发起退货，并等待 SSE 确认卡片。
2. 运行 `docker compose restart agent`，等待 Agent 就绪，再刷新会话。
3. 核对待确认申请的订单、明细和理由，确认后检查售后列表。
4. 使用同一确认编号再次提交，通过返回错误和售后列表确认业务只写入一次。
