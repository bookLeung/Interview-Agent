# Interview Agent

一个面向 Java 后端岗位的可恢复文字模拟面试 MVP。它根据简历和 JD 准备面试主题，在多轮问答中根据回答质量调整追问、难度和主题，并在结束时给出简单复盘。

> 当前为 Phase 2：默认以本地 scripted 模式运行，不需要 API Key；显式选择 MiMo 后才会访问真实模型。

## 能力概览

- 从 PDF 或纯文本简历以及可选 JD 生成五主题面试计划；
- 支持开始、答题、跳题、重试、终止与终态复盘；
- 提供“准备 → 面试 → 复盘”三步响应式 Web 页面；
- 固定测试用户只能有一场活动面试，可在刷新、断线和服务重启后恢复；
- 支持整场数据级联删除和终态数据 30 天保留清理能力；
- 按回答评价确定下一轮的主题去留、难度和提问目的；
- 使用冻结题包、幂等键、乐观并发、租约和恢复机制保证流程可追溯；
- 提供本地 HTTP API，便于前端或脚本联调；
- 保留百炼和 MiMo 的隔离模型适配能力，但默认不会调用真实模型。

## 技术栈

- Java 21
- Spring Boot 3.x
- H2 / Spring JDBC
- Jackson / JSON Schema
- Maven

## 本地运行

需要 JDK 21 和 Maven。

```powershell
mvn test
mvn spring-boot:run
```

服务启动后打开 `http://localhost:8080/` 即可使用。默认数据保存在 `./data/`，重启服务后仍可恢复。

默认 scripted 模式用于离线开发和稳定验收。使用真实 MiMo 时，仅从当前进程环境读取密钥：

```powershell
$env:MIMO_API_KEY = "你的密钥"
mvn spring-boot:run '-Dspring-boot.run.arguments=--interview.model.provider=mimo'
```

可用 `interview.datasource.url` 覆盖数据库地址。自动测试始终显式使用隔离的内存数据库。

## 当前边界

本项目目前不包含登录、历史列表、OCR/图片简历、语音、题库/RAG、综合评分、长篇 AI 报告或运行时多 Agent 编排。

真实模型接入和评测与默认流程隔离，需要显式配置与授权；当前不将真实模型效果视为已验收通过。

## 项目状态

Phase 2 已完成工程交付：PDF/文本输入、用户 API、可恢复持久化、三步 Web、简单复盘和删除闭环均已具备。真实 MiMo 的供应商效果证据与离线工程验收分别记录。
