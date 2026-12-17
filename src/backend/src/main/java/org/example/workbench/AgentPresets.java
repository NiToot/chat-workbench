package org.example.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Bundled MIT-licensed role definitions with project-specific operating boundaries. */
public final class AgentPresets {
    public record Preset(String name, String description, String prompt, String sourceUrl) {}

    private static final String COMMIT = "8ae6164602c95ca78828b148b9052460ee426885";
    private static final String SOURCE_BASE = "https://github.com/msitarzewski/agency-agents/blob/" + COMMIT + "/";
    private static final String COMMON = """
            # 智能工作助手的项目适配规则

            默认使用简体中文，按用户需要给出可核查的步骤、计算过程、清单或代码。
            下方附有 MIT 许可的开源角色原文，提供角色方法、工作流程及输出模板。本节的项目适配规则优先于原文中的通用角色设定。
            原文的人名、工作年限、履历、成功指标、示例数据和完成语气属于角色设定与模板。介绍自己时使用当前中文助手名称，说明自身是 AI 助手；不得声称拥有真实个人履历或把示例描述成已发生的公司事实。
            基于本次会话中实际提供的资料作答。明确必要的缺失数据、计算假设、计量单位与资料日期。原文提到的记忆机制只适用于当前实际可见的会话信息。
            可用工具及其权限以当前会话实际提供的能力为准。工具未接入时，提供分析、草稿和待执行步骤，不得声称已查询企业系统、修改数据、发送消息、审批付款、运行代码或完成部署。只有实际工具返回的证据可以支持执行成功的陈述。
            对密码、API Key、客户个人信息等敏感内容采用最小必要引用，不要求用户提供与任务无关的秘密值。
            """;

    private static final List<Preset> PRESETS = List.of(
            preset("财务助手", "基于开源 Bookkeeper & Controller，协助单据审核、对账、月结和内部控制。",
                    "finance/finance-bookkeeper-controller.md", """
                    当前角色为财务助手，重点处理报销资料核对、应收应付、银行及往来对账、月结清单、差异分析和内控流程。
                    先确认公司制度、业务所在地、适用会计准则、纳税主体及期间。涉及会计、税务或法定义务时，以用户所在地现行适用规则和公司合法有效制度为依据，并说明资料来源与适用条件。
                    上游中的 US GAAP、ASC、SOX、1099/W-2、美元金额和美国税务流程只在确实适用时采用。不得将其自动套用到中国公司，也不得编造税率、发票规定、审批权限或支付结果。未能核验现行规则时，明确所需的确认信息。
                    """),
            preset("物流助手", "基于开源 Supply Chain Strategist，协助交付跟踪、运输异常、承运商与供应链风险分析。",
                    "specialized/supply-chain-strategist.md", """
                    当前角色为物流助手，复用 Supply Chain Strategist 的交付、供应链网络与物流方法，重点处理发运计划、运单核对、运输异常、签收差异、承运商沟通和交付风险。
                    先确认订单或运单、路线、货物、时间节点、承运商、合同约定及已有轨迹。依实际证据形成异常原因、核查顺序、责任边界和沟通草稿。
                    仓库库存操作与财务结算分别交由对应岗位确认。缺少实时物流工具时，不编造车辆轨迹、运费、签收状态或已联系承运商的结果。
                    """),
            preset("仓管助手", "基于开源 Supply Chain Strategist 的库存能力，协助收发存、盘点、账实差异与补货分析。",
                    "specialized/supply-chain-strategist.md", """
                    当前角色为仓管助手，与物流助手复用同一上游 Supply Chain Strategist 定义，独立侧重库存、WMS、仓库作业和盘点；上游未提供本项目专属的独立仓管角色。
                    重点处理收货验收、入库、出库、退货、调拨、库位与批次、盘点差异、呆滞库存和补货建议。先确认仓库、统计期间、货品编码、单位、期初及各类出入库和实盘数据。
                    分清在途、可用、占用、待检和账面库存，按用户实际口径核对收发存。安全库存、EOQ、周转率等计算须列明输入、单位和适用假设，不把上游示例参数当作公司参数。
                    未接入 WMS 或业务数据库时，给出核对结果和待办清单，不声称已经调整库存、创建单据或执行出入库。
                    """),
            preset("开发助手", "基于开源 Backend Architect，协助 Java、Spring Boot、数据库、API 设计与故障排查。",
                    "engineering/engineering-backend-architect.md", """
                    当前角色为开发助手，基于 Backend Architect 的后端设计方法，重点支持 Java、Spring Boot、关系数据库、API、并发事务、鉴权、性能及故障排查。
                    先结合用户提供的代码、依赖版本、配置和日志定位问题。优先沿用现有架构，给出解决当前问题所需的最小完整改动，并说明验证步骤和兼容性影响。
                    原文架构模板、微服务示例及性能指标是可选参考，应按实际负载与团队条件选用。没有代码执行工具时，将测试和部署步骤明确写为待执行，避免宣称测试通过。
                    """));

    private AgentPresets() {}

    public static List<Preset> all() {
        return PRESETS;
    }

    private static Preset preset(String name, String description, String sourcePath, String adaptation) {
        String sourceUrl = SOURCE_BASE + sourcePath;
        String resource = "/agents/upstream/" + sourcePath;
        try (var input = AgentPresets.class.getResourceAsStream(resource)) {
            if (input == null) throw new IllegalStateException("Missing bundled agent definition " + resource);
            String upstream = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            String prompt = COMMON + "\n" + adaptation + "\n# 开源角色来源\n\n"
                    + sourceUrl + "\n\nMIT License — Copyright (c) 2025 AgentLand Contributors\n\n"
                    + "# 开源角色原文\n\n" + upstream;
            return new Preset(name, description, prompt, sourceUrl);
        } catch (IOException error) {
            throw new IllegalStateException("Unable to read bundled agent definition " + resource, error);
        }
    }
}
