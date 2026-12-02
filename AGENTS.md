# SmartShop AI 开发约定

- 以 `项目开发任务.txt` 为项目范围。在 `docs/implementation-plan.md` 更新阶段状态，在 `docs/verification.md` 记录已经执行的验证和环境限制。
- `backend-java` 拥有商城数据、最终授权和业务状态变更。数据库变更通过 Flyway 追加迁移。应用日志不得记录 JWT、内部凭证或订单原始隐私字段。
- Java 后端使用 `controller`、`service`、`mapper` 分层。Service 采用接口与实现类，组件依赖使用 `@Autowired`。简单 SQL 在 Mapper 接口注解中编写，联表或动态 SQL 放进 `src/main/resources/mapper` 的 XML，业务校验和事务由 Service 实现管理。
- `agent-python` 拥有会话执行、检索、工具策略和确认流程。所有商城数据读取和写入经 Java API，模型输出不授予写入权限。
- `frontend-vue` 使用同源 `/api` 地址。从浏览器通过 Java 网关建立 SSE，工具状态、确认信息和当前会话以服务端事件为准。
- 运行 `mvn -f backend-java/pom.xml test`、在 `agent-python` 运行 `python -m pytest`、在 `frontend-vue` 运行 `npm run build`。改动跨服务契约时运行 `python tests/e2e.py` 并同步更新 `docs/openapi.yaml`。
- `.env` 和运行数据不进入版本库。应用密钥通过环境变量注入，开发环境配置见 README。
