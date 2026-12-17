# 默认助手的开源来源与项目适配

核验日期为 2026-11-16。默认定义来自 msitarzewski/agency-agents，固定提交为 `8ae6164602c95ca78828b148b9052460ee426885`。下载按该提交进行，运行时从应用资源读取，更新上游需要重新核验内容、许可证并发布应用。[固定提交](https://github.com/msitarzewski/agency-agents/tree/8ae6164602c95ca78828b148b9052460ee426885)

仓库采用 MIT License，版权声明为 `Copyright (c) 2025 AgentLand Contributors`。本项目完整保留原始定义及 LICENSE，原文位于 `src/backend/src/main/resources/agents/upstream/`，随 JAR 分发。MIT 允许使用、修改及分发，并要求保留版权和许可声明。[上游许可证](https://github.com/msitarzewski/agency-agents/blob/8ae6164602c95ca78828b148b9052460ee426885/LICENSE)

## 四个助手的对应关系

- 财务助手采用 **Bookkeeper & Controller**。原定义包含日常账务、往来对账、月结、凭证资料、内控与审计准备。适配前缀要求先确认公司制度和业务所在地，再采用相应会计、税务规则。上游 US GAAP、ASC、SOX、1099/W-2 等美国语境内容仅在实际适用时使用。[财务角色原文](https://github.com/msitarzewski/agency-agents/blob/8ae6164602c95ca78828b148b9052460ee426885/finance/finance-bookkeeper-controller.md)
- 物流助手采用 **Supply Chain Strategist**，独立侧重运输、发运、交付跟踪、承运商沟通与供应链异常。原文的 Logistics & Warehousing Management、Quality & Delivery Control、Supply Chain Operations Optimization 提供相关方法。[供应链角色原文](https://github.com/msitarzewski/agency-agents/blob/8ae6164602c95ca78828b148b9052460ee426885/specialized/supply-chain-strategist.md)
- 仓管助手复用同一 **Supply Chain Strategist**，独立侧重收发存、库位批次、盘点、账实差异和补货。原文包含 Inventory Management Strategies、WMS、FIFO、循环盘点与库存准确率。本次核验的仓库树未找到单独以 warehouse 或 inventory 命名的角色文件，因此保留真实上游名称并说明复用关系。[库存与仓储方法原文](https://github.com/msitarzewski/agency-agents/blob/8ae6164602c95ca78828b148b9052460ee426885/specialized/supply-chain-strategist.md)
- 开发助手采用 **Backend Architect**，适配为 Java、Spring Boot、关系数据库、API、并发事务和故障排查。原定义提供 API 契约、鉴权、数据迁移、可靠性、监控及架构设计方法，Java 技术栈侧重由本项目增加。[后端角色原文](https://github.com/msitarzewski/agency-agents/blob/8ae6164602c95ca78828b148b9052460ee426885/engineering/engineering-backend-architect.md)

## 运行时组合方式

`AgentPresets.all()` 提供四个 `Preset(name, description, prompt, sourceUrl)`。每个 prompt 由中文通用适配规则、岗位侧重、固定来源链接及完整上游定义组成。上游资源保持下载原字节，项目适配集中在 `AgentPresets.java`。

中文适配规则约束角色履历、示例数据、成功指标和已完成语气的使用。回复依据实际资料和可见会话信息，工具能力以当前系统真实接入情况为准。系统只在收到实际工具执行证据时陈述业务操作已完成。财务、物流、仓管各有独立岗位侧重。

这批资源提供角色定义、方法与模板。实际财务制度、订单轨迹、库存记录以及 ERP/WMS 工具权限由本项目的业务接入提供，来源仓库中的软件清单与指标示例不证明已经完成这些接入。

## 下载文件 SHA-256

- `LICENSE` — `9a45258434d5cedf0af73c9ad4771373701225038d246c49219026c33677f66f`
- `finance/finance-bookkeeper-controller.md` — `5510a24274d8f7897ca3f4df2c3318262138a2c82827b37dd2489dcfca8de75a`
- `specialized/supply-chain-strategist.md` — `aa6c0f0e7bfc7948a9ac5c76d3a0c140c54a59393eac54bdf15b12a9555662da`
- `engineering/engineering-backend-architect.md` — `ac717bde4848d7663fff8a3c7edc711fd119256de6a7ce38c036619372f42c99`

维护时先核验新提交的原始定义及许可证，再更新固定 SHA、资源、适配规则与此处哈希。业务编辑过的提示词由接入层按其版本管理策略处理。
