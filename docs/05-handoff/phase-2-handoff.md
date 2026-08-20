# Phase 2 最终交接（可用文字版 MVP）

## 交付结论

Phase 2 已在 Phase 1 冻结面试内核外完成普通用户文字面试闭环。未修改 `DecisionPolicy`、冻结单轮数据集、多轮脚本语义或历史模型报告。

## 已交付能力

- PDF 或粘贴文本简历、可选 JD；PDF 全程内存处理并限制大小、页数与字符数。
- 固定测试用户的单活动场次约束，支持页面刷新、断线和文件数据库重启恢复。
- 普通用户安全 API 与响应式三步 Web：准备、面试、简单复盘。
- 提交幂等、乐观并发、失败检查点与用户重试继续复用 Phase 1 核心链路。
- 复盘从已有业务事实确定性聚合，不额外调用模型；包含结束原因、时长、题目统计、主题结果、建议复习点和完整问答。
- 本场数据事务级联删除；提供默认 30 天终态数据清理能力。
- 运行时可在 `scripted` 与真实 `mimo-v2.5` 之间显式选择；密钥只读取当前进程环境。

## 运行

默认离线模式：

```powershell
mvn spring-boot:run
```

打开 `http://localhost:8080/`。真实 MiMo 模式见根目录 `README.md`。

## 验证

```powershell
mvn -q '-Dtest=JdbcInterviewStoreOwnershipTest,InterviewUserControllerTest,PdfResumeTextExtractorTest' test
mvn -q package
mvn -q -Preal-mimo-smoke test
node --check src/main/resources/static/app.js
```

本次实际结果：

- Phase 2 专项测试通过。
- `mvn -q package` 通过，共执行 218 项测试，`Failures: 0, Errors: 0`。
- `node --check src/main/resources/static/app.js` 通过。
- `mvn -q -Preal-mimo-smoke test` 通过，`mimo-v2.5` 成功返回并记录 46 tokens。
- 真实 MiMo 用户准备链路能够安全落到 `PREPARING` 可重试检查点；本次两次结构化简历响应均未能通过解码/合同处理，重试未推进版本且没有返回内部异常。这证明 Phase 2 的失败恢复语义成立，但不构成真实模型准备效果通过。

离线工程验收与真实模型效果分开：默认构建不读取密钥、不访问网络；MiMo 冒烟只证明供应商连通与运行配置可用，不把历史 I5 效果门槛改写为通过。

## 后续边界

登录、历史列表、OCR、语音、题库/RAG、综合评分、长篇报告和多场趋势仍属于后续阶段。
