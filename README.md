# SmartShop AI

面向 3C 电商的智能客服与售后系统。顾客可以查询商品和物流、获取带知识来源的答案、筛选推荐、确认退货和提交工单。客服可以审核售后、接管工单、编辑回复建议并与顾客沟通。

```mermaid
flowchart LR
  Vue[Vue 3 商城与客服台] -->|REST / SSE| Java[Spring Boot 业务与网关]
  Java --> MySQL[(MySQL)]
  Java --> Redis[(Redis)]
  Java <--> Agent[FastAPI 与 LangGraph Harness]
  Agent --> PG[(PostgreSQL / pgvector)]
  Agent --> Model[Fake 或模型 API]
```

## 启动

需要 Docker Engine 或 Docker Desktop、支持 `up --wait` 的 Docker Compose，以及 Python 3.11+。首次构建时需要访问镜像和依赖仓库。

```sh
python scripts/init_env.py
docker compose config --quiet
docker compose up -d --build --wait
```

访问 [本地商城](http://127.0.0.1:8088/)。可在 `.env` 用 `SMARTSHOP_WEB_PORT` 修改端口。Java 会执行 Flyway 迁移，PostgreSQL 在数据卷首次创建时启用 `vector`，Agent 启动时建立 Checkpoint 和知识库。`docker compose down` 停止服务并保留数据卷。

### 演示账号

所有演示账号的密码取自 `.env` 的 `SMARTSHOP_DEMO_PASSWORD`，由初始化脚本生成。

| 邮箱 | 角色与操作 |
| --- | --- |
| `customer@smartshop.test` | 顾客，演示查询与售后 |
| `other@smartshop.test` | 第二位顾客，演示订单与会话隔离 |
| `support@smartshop.test` | 客服，演示售后审核与工单接管 |
| `admin@smartshop.test` | 管理员，演示业务管理 |

`SMARTSHOP_DEMO_ENABLED=false` 可跳过演示数据和账号初始化。设置 `SMARTSHOP_ADMIN_EMAIL` 与 `SMARTSHOP_ADMIN_PASSWORD` 可以首次启动时创建管理员。演示使用模拟物流事件，售后申请与审核状态保存在业务数据库中，资金退款需要单独的支付系统。

### 模型选择

默认的 `fake` 模式以可复现的意图识别和生成规则驱动工具调用，业务查询、向量检索、会话与售后写入走实际服务。要使用兼容 OpenAI Chat Completions 的服务，在 `.env` 设置以下环境变量并重建 Agent 容器：

```dotenv
AGENT_MODEL_MODE=openai
AGENT_MODEL_NAME=gpt-4o-mini
AGENT_MODEL_BASE_URL=https://api.openai.com/v1
AGENT_MODEL_API_KEY=
```

将服务商提供的 API Key 填入本地配置后，运行 `docker compose up -d agent`。也可配置 `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` 与 `OTEL_EXPORTER_OTLP_TRACES_HEADERS` 将 Agent 追踪发往 collector 或 Langfuse OTLP 入口。

#### DeepSeek Flash

在 DeepSeek 开放平台创建 API Key。官方当前推荐模型名 `deepseek-flash`，对应 DeepSeek V4.1 Flash，旧的 `deepseek-v4-flash` 名称也会路由到该模型。[DeepSeek API Keys](https://platform.deepseek.com/api_keys) · [官方模型信息](https://api-docs.deepseek.com/quick_start/pricing/)

在项目根目录的 `.env` 中设置以下变量，把真实 Key 填在最后一行等号后。

```dotenv
AGENT_MODEL_MODE=openai
AGENT_MODEL_NAME=deepseek-flash
AGENT_MODEL_BASE_URL=https://api.deepseek.com
AGENT_MODEL_API_KEY=
```

Agent 请求 DeepSeek 官方地址时会关闭思考模式，以支持意图路由所需的指定函数调用。[DeepSeek Chat Completions 文档](https://api-docs.deepseek.com/api/create-chat-completion/)

使用 Docker Compose 时，在根目录执行 `docker compose up -d --build agent`。对于 Windows 原生启动，先停止原 Agent，在新的 PowerShell 窗口从项目根目录运行以下命令。`pip install -e .` 为已有虚拟环境补齐依赖。Agent 会自动读取根目录的 `.env`，进程环境中已有的变量优先。

```powershell
cd agent-python
& '.\.venv\Scripts\python.exe' -m pip install -e .
& '.\.venv\Scripts\python.exe' -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

启动后查看 Agent 的 `agent_settings` 日志，预期 `modelMode` 为 `openai`，`modelName` 为 `deepseek-flash`，`keyConfigured` 为 `true`。发出一条客服消息后，`model_usage` 表示模型 API 已成功返回。

## 可复现演示

按下列步骤使用干净的演示数据库。

1. 用顾客账号打开客服，询问「蓝牙耳机单侧没有声音，如何排查？」并查看知识来源。
2. 再发送「我上周买的蓝牙耳机左边没有声音了，可以退货吗？另外帮我推荐一款 500 元以内、支持主动降噪的耳机。」查看过滤后的商品与待确认草稿。
3. 打开售后页面检查申请列表，再回到对话确认提交。新申请应出现在售后列表中。
4. 输入「查询 ORD-1001 的物流」，再查询 `ORD-2001`，核对本人订单可查及其他账号订单受限。
5. 输入「我要投诉 ORD-1001 的配送延迟，请人工客服帮我处理」，确认工单后用客服账号接管，检查摘要和建议，编辑建议并回复。切回顾客账号检查回复。

## 开发与验证

本地开发需要 Java 21、Maven 3.9+、Python 3.11+ 和 Node 22.18+。各条命令在对应目录运行。

```sh
# backend-java
mvn verify

# agent-python，建议在虚拟环境中执行
python -m pip install -e '.[dev]'
python -m ruff check .
python -m pytest

# frontend-vue
npm ci
npm run build
npm test
```

如需独立启动服务，把根目录 `.env` 中的 `SMARTSHOP_JWT_SECRET`、`SMARTSHOP_INTERNAL_SECRET`、`SMARTSHOP_DEMO_ENABLED` 和 `SMARTSHOP_DEMO_PASSWORD` 导入 Java 进程环境，在 `backend-java` 执行 `mvn spring-boot:run`。在 `agent-python` 执行 `python -m uvicorn app.main:app --port 8000`，Agent 会从根目录的 `.env` 读取内部通信密钥和模型配置。最后在 `frontend-vue` 执行 `npm run dev`，浏览器打开 Vite 开发地址。这套开发配置默认使用 H2 和 SQLite。Java 就绪地址为 `/actuator/health/readiness`，Agent 使用 `/health` 和 `/ready`，Java Swagger 使用 `/swagger-ui/index.html`。[Vite 开发地址](http://127.0.0.1:5173/)

若在 Windows 原生进程中把 Agent 切换到 `AGENT_DATABASE_URL` 指向的 PostgreSQL，启动 Uvicorn 时加入 `--loop app.serve:selector_loop`。

Compose 启动后在根目录执行 `python tests/e2e.py`。测试会在演示库中创建售后和工单，建议在专用的干净测试环境执行。用 `SMARTSHOP_TEST_URL` 指定代理地址。真实模型与数据库的可选测试、覆盖情况和本次执行结果见 [验证报告](docs/verification.md)。

浏览器测试也需要干净的演示数据库。在 `frontend-vue` 执行 `npx playwright install chromium`，将 `.env` 中的 `SMARTSHOP_DEMO_PASSWORD` 导入环境，并将 `SMARTSHOP_BROWSER_URL` 设置为商城地址，再运行 `npm run test:browser`。如果本机已有 Chrome 或 Edge，可设置 `SMARTSHOP_BROWSER_CHANNEL=chrome` 或 `msedge` 使用现有浏览器。

## 项目文档

- [阶段实施计划](docs/implementation-plan.md)
- [系统架构与核心工作流](docs/architecture.md)
- [Agent Harness 设计](docs/harness.md)
- [HTTP 与 SSE 接口](docs/api.md)
- [OpenAPI 契约](docs/openapi.yaml)
- [数据库初始化](database/README.md)
