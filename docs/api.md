# HTTP 与 SSE 接口

默认 Web 入口为 `http://127.0.0.1:8088`。REST 请求使用 JSON，登录后通过 `Authorization: Bearer <JWT>` 提供身份。接口字段见 [OpenAPI 契约](openapi.yaml)。普通业务功能可独立调用 Spring Boot API。

## 公开入口

| 路径 | 用途 |
| --- | --- |
| `POST /api/auth/login` | 邮箱与密码登录 |
| `GET /api/products` | 实时商品、价格和库存过滤 |
| `GET /api/orders`、`GET /api/orders/{orderId}` | 顾客订单列表与订单详情 |
| `GET /api/orders/{orderId}/logistics` | 物流单与事件 |
| `GET /api/returns`、`POST /api/returns/eligibility` | 售后查询和资格校验 |
| `POST /api/returns`、`PATCH /api/returns/{id}` | 普通业务入口提交售后、客服审核 |
| `GET /api/tickets`、`GET /api/tickets/{id}` | 工单列表、摘要、建议与处理记录 |
| `PATCH /api/tickets/{id}`、`POST /api/tickets/{id}/messages` | 接管、编辑建议、推进状态与回复 |
| `POST /api/ai/chat`、`POST /api/ai/approve` | 消息处理与确认，响应为 SSE |
| `GET /api/ai/sessions/{sessionId}` | 查询当前用户的会话历史和待确认草稿 |
| `/api/admin/products`、`/api/admin/skus` | 管理员维护 SPU、SKU、上下架、价格和库存 |
| `/api/admin/orders`、`/api/admin/policy`、`/api/admin/staff` | 管理员维护订单状态、物流、退货规则与客服账号 |

### SSE 事件

客户端发送 `Accept: text/event-stream`。每个帧的 `data` 用 JSON 编码，帧之间以空行分隔。SSE 起流后出现的模型、工具或业务异常通过 `error` 事件传递。起流前的拒绝使用 HTTP 状态与 JSON 错误。

| 事件名 | 载荷字段 |
| --- | --- |
| `token` | `text` |
| `tool_start`、`tool_end` | `name`、`toolCallId`，结束时包含结果状态与耗时 |
| `approval_required` | `approvalId`、`kind`、`orderId`、`orderItemId`、`reason`、`expiresAt`、`description` |
| `error` | `code`、`message`、`traceId` |
| `done` | `runId`、`traceId`、`sessionId`、`message`、`recommendations`、`citations`、`pending`、`aftersale`、`ticket` |

Java 的 AI 网关转发认证主体、用户 JWT 和 `X-Trace-Id`，并检查会话归属。Agent 回调 Java 时调用对应的 `/internal` 路由。双方先校验 `X-Internal-Secret`，Java 随后基于 JWT 重新应用订单归属和角色规则。受控写入携带独立的确认凭证和幂等键。浏览器在网络中断后可以读取已有会话状态，确定是否继续确认或重发消息。
