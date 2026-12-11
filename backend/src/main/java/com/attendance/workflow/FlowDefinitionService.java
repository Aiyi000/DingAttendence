package com.attendance.workflow;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.LeaveTypeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.LeaveType;
import com.attendance.service.NotificationService;
import com.attendance.model.Approval;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.service.Jsons;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.dto.DefJson;
import org.dromara.warm.flow.core.dto.NodeJson;
import org.dromara.warm.flow.core.dto.SkipJson;
import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.entity.Node;
import org.dromara.warm.flow.core.entity.Skip;
import org.dromara.warm.flow.core.enums.NodeType;
import org.dromara.warm.flow.core.service.DefService;
import org.dromara.warm.flow.core.utils.ExpressionUtil;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 流程定义管理服务：钉钉设计器画布的步骤模型 ⇄ WarmFlow 定义的互转。
 *
 * 编辑模型（前端画布）：steps = 审批人 / 抄送人 / 条件分支 的纵向序列，
 * 发起人是固定开始节点，不在 steps 里。
 * WarmFlow 模型：开始节点 → 任务节点 / 互斥网关（条件分支）→ 结束节点；
 * 抄送人节点不产生审批任务，只记录在定义 ext 的 cc 配置里，流程经过时写操作日志。
 *
 * 规则映射（permissionFlag）：
 *   DEPT_MANAGER  → ${deptManager}（发起时写入流程变量）
 *   SUPERIOR      → ${superior}（发起时写入流程变量：本部门负责人；申请人本人是负责人时为首位 HR）
 *   SELF_SELECT   → ${selfSelected_<节点编码>}（发起时由申请人选择，写入流程变量）
 *   ROLE          → role:HR / role:ADMIN / role:DEPT_MANAGER
 *   SPECIFIC_USER → user:<id>；ANY_ONE / ALL → user:<id>@@user:<id>……
 * 多人审批方式：multiMode ALL → nodeRatio "100"（会签），否则 "0"（或签）。
 *
 * 节点映射（WarmFlow 1.8.9）：
 *   APPROVER / HANDLER —— 任务节点（nodeType 1）。HANDLER 在节点 ext 标记 kind=HANDLER，
 *     由审批服务层按“办理”处理（无通过/驳回，只办理后继续）；APPROVER 的 approvalType
 *     （MANUAL/AUTO_PASS/AUTO_REJECT）与 emptyHandler（SKIP/TO_ADMIN）也存在节点 ext，
 *     由审批服务层的自动推进（autoAdvance）执行，引擎本身无此概念。
 *   CONDITION —— 互斥网关（nodeType 3）。组内多条件用嵌套互斥网关实现
 *     （G --c1--> NG --c2--> 分支入口；任一条件不满足走默认边到汇合点）。
 *     没有任何条件的分支为默认分支（其他情况），总是命中；没有默认分支时自动补一条指向汇合点的默认边，
 *     保证条件全不满足时流程也能继续（否则 WarmFlow 会抛 NULL_CONDITION_VALUE_NODE）。
 *   PARALLEL —— 并行网关对（nodeType 4，分流网关 + 汇合网关）：全部分支同时执行，
 *     汇合网关等全部分支完成后才继续（WarmFlow 的 isGenerateNewTask 机制）。
 *   INCLUSIVE —— 包容网关对（nodeType 5）：条件满足的分支都执行，全部完成后才继续。
 *     组内多条件无法用嵌套网关表达（失败路径会提前触发汇合），改为发起时在 Java 里算出
 *     派生变量 inc_<网关编码>_b<分支>g<组>（true/false），边条件为 eq@@变量|true，
 *     原始条件组存在分流网关节点的 ext（incGroups）里供解析回显。
 *     至少要有一个无条件分支（否则条件全不满足时引擎抛错），没有时自动补一条空分支。
 *   ROUTE —— 互斥网关（nodeType 3），命中分支的边直接指向目标节点编码（定义层跳转，
 *     等价于 WarmFlow 的 passAtWill 任意跳转）；未命中走默认边继续正常流程。
 *   CC —— 不产生节点，只存在定义 ext 的 cc 配置里，流程经过时写操作日志。
 *
 * 版本：发布新版本不影响已运行实例（实例绑定旧 definitionId；publish 时旧已发布版本
 * 有运行实例则变“已失效”，无则变“未发布”——这是 WarmFlow 1.8.9 自身的行为）。
 */
@Service
public class FlowDefinitionService {

    private static final List<String> FLOW_CODES =
            List.of("leave-approval", "overtime-approval", "trip-approval", "makeup-approval");

    private final AttendancePermissionHandler permissionHandler;
    private final UserMapper userMapper;
    private final OperationLogService logService;
    private final NotificationService notificationService;
    private final LeaveTypeMapper leaveTypeMapper;

    public FlowDefinitionService(AttendancePermissionHandler permissionHandler,
                                 UserMapper userMapper, OperationLogService logService,
                                 NotificationService notificationService,
                                 LeaveTypeMapper leaveTypeMapper) {
        this.permissionHandler = permissionHandler;
        this.userMapper = userMapper;
        this.logService = logService;
        this.notificationService = notificationService;
        this.leaveTypeMapper = leaveTypeMapper;
    }

    /**
     * 全部流程编码：固定 4 个 + leave_types 表里去重后的非空 flowCode
     *（婚假/产假/丧假等按假期类型分流的新流）。
     */
    public List<String> allFlowCodes() {
        List<String> codes = new ArrayList<>(FLOW_CODES);
        for (LeaveType t : leaveTypeMapper.findAllOrdered()) {
            if (StrUtil.isNotBlank(t.getFlowCode()) && !codes.contains(t.getFlowCode())) {
                codes.add(t.getFlowCode());
            }
        }
        return codes;
    }

    private DefService defService() {
        return FlowEngine.defService();
    }

    // ================= 查询 =================

    /** 全部流程的当前定义（已发布优先，否则最新版本；含假期类型分流的新流）。 */
    public List<FlowDefinitionDto> listAll() {
        List<FlowDefinitionDto> result = new ArrayList<>();
        for (String flowCode : allFlowCodes()) {
            result.add(getByFlowCode(flowCode));
        }
        return result;
    }

    /** 某 flowCode 的当前定义；从未创建过时返回只有 flowCode/flowName/type 的空定义。 */
    public FlowDefinitionDto getByFlowCode(String flowCode) {
        String type = typeOf(flowCode);
        List<Definition> all = defService().getByFlowCode(flowCode);
        Definition current = pickCurrent(all);
        if (current == null) {
            FlowDefinitionDto dto = new FlowDefinitionDto();
            dto.setFlowCode(flowCode);
            dto.setFlowName(flowNameOf(flowCode));
            dto.setType(type);
            dto.setSteps(List.of());
            dto.setNodeCount(0);
            return dto;
        }
        Definition full = defService().getAllDataDefinition(current.getId());
        FlowDefinitionDto dto = toDto(full);
        dto.setActivityStatus(current.getActivityStatus());
        dto.setVersionState(versionStateOf(current, all));
        // 草稿信息：最新未发布版本
        Definition draft = latestUnpublished(all);
        dto.setHasDraft(draft != null);
        if (draft != null) {
            dto.setDraftDefinitionId(draft.getId());
            dto.setDraftVersion(draft.getVersion());
        }
        return dto;
    }

    /** 按定义 id 取某版本（含节点/连线），供编辑已有草稿。 */
    public FlowDefinitionDto getById(Long definitionId) {
        Definition def = defService().getAllDataDefinition(definitionId);
        if (def == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        return toDto(def);
    }

    /** 某 flowCode 的全部版本（按版本号倒序）。 */
    public List<FlowVersionDto> versions(String flowCode) {
        List<Definition> all = defService().getByFlowCode(flowCode);
        all.sort((a, b) -> Integer.compare(parseVersion(b.getVersion()), parseVersion(a.getVersion())));
        List<FlowVersionDto> result = new ArrayList<>();
        for (Definition d : all) {
            FlowVersionDto v = new FlowVersionDto();
            v.setDefinitionId(d.getId());
            v.setVersion(d.getVersion());
            v.setIsPublish(d.getIsPublish());
            v.setActivityStatus(d.getActivityStatus());
            v.setVersionState(versionStateOf(d, all));
            v.setCreatedAt(fmt(d.getCreateTime()));
            v.setUpdatedAt(fmt(d.getUpdateTime()));
            result.add(v);
        }
        return result;
    }

    // ================= 新建 / 编辑草稿 / 发布 =================

    /** 新建流程（仅用于 4 个固定申请类型中尚无定义的那个）。 */
    @Transactional
    public FlowDefinitionDto createFlow(FlowDefinitionDto dto) {
        requireKnownFlowCode(dto.getFlowCode());
        List<Definition> existing = defService().getByFlowCode(dto.getFlowCode());
        if (existing != null && !existing.isEmpty()) {
            throw new IllegalStateException("流程已存在（" + dto.getFlowCode() + "），请编辑现有流程");
        }
        // 新建时调用方传了流程名就用调用方的（flowNameOf 只认识内置的几条流，
        // 新假期类型的流名若被覆盖会直接显示成 flowCode，如 nursing-approval）。
        if (StrUtil.isBlank(dto.getFlowName())) dto.setFlowName(flowNameOf(dto.getFlowCode()));
        validateSteps(dto.getSteps());
        DefJson defJson = buildDefJson(dto, null);
        defJson.setIsPublish(0);
        Definition created = defService().importDef(defJson);
        ensureActivity(created.getId());
        logService.log("流程自定义", "新建流程", "FLOW", dto.getFlowCode(),
                "新建流程定义：" + dto.getFlowName(), null);
        return getByFlowCode(dto.getFlowCode());
    }

    /**
     * 编辑草稿：definitionId 指向已发布版本时，导入为一个新草稿版本（不改动已发布版本）；
     * 指向草稿版本时，原地更新该草稿。
     */
    @Transactional
    public FlowDefinitionDto updateDraft(Long definitionId, FlowDefinitionDto dto) {
        Definition target = defService().getAllDataDefinition(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        requireKnownFlowCode(dto.getFlowCode());
        if (!target.getFlowCode().equals(dto.getFlowCode())) {
            throw new IllegalStateException("不能修改流程编码（" + target.getFlowCode() + " → " + dto.getFlowCode() + "）");
        }
        // 草稿改名：调用方传了流程名就用调用方的（之前无条件沿用旧名，已建草稿改不了名）。
        if (StrUtil.isBlank(dto.getFlowName())) dto.setFlowName(target.getFlowName());
        validateSteps(dto.getSteps());
        Definition result;
        if (Integer.valueOf(1).equals(target.getIsPublish())) {
            // 编辑已发布流程 → 新草稿版本
            DefJson defJson = buildDefJson(dto, null);
            defJson.setIsPublish(0);
            result = defService().importDef(defJson);
            ensureActivity(result.getId());
        } else {
            // 编辑草稿 → 原地更新
            DefJson defJson = buildDefJson(dto, target);
            defJson.setId(target.getId());
            defJson.setVersion(target.getVersion());
            defJson.setIsPublish(target.getIsPublish());
            try {
                defService().saveDef(defJson, false);
            } catch (Exception e) {
                throw new IllegalStateException("保存流程草稿失败：" + e.getMessage(), e);
            }
            ensureActivity(target.getId());
            result = defService().getById(target.getId());
        }
        logService.log("流程自定义", "保存草稿", "FLOW", dto.getFlowCode(),
                "保存流程草稿：" + dto.getFlowName() + "（版本 " + result.getVersion() + "）", null);
        return toDto(defService().getAllDataDefinition(result.getId()));
    }

    /** 发布某版本：该版本变已发布；旧已发布版本按 WarmFlow 规则变已失效/未发布；运行中实例不受影响。 */
    @Transactional
    public FlowDefinitionDto publish(Long definitionId) {
        Definition target = defService().getById(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        if (Integer.valueOf(1).equals(target.getIsPublish())) {
            return getByFlowCode(target.getFlowCode());
        }
        defService().publish(definitionId);
        ensureActivity(definitionId);
        logService.log("流程自定义", "发布流程", "FLOW", target.getFlowCode(),
                "发布流程：" + target.getFlowName() + "（版本 " + target.getVersion() + "）", null);
        return getByFlowCode(target.getFlowCode());
    }

    /** 取消发布：仅当该版本没有任何流程实例时 WarmFlow 才允许（否则抛错）。 */
    @Transactional
    public FlowDefinitionDto unpublish(Long definitionId) {
        Definition target = defService().getById(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        defService().unPublish(definitionId);
        logService.log("流程自定义", "取消发布", "FLOW", target.getFlowCode(),
                "取消发布流程：" + target.getFlowName() + "（版本 " + target.getVersion() + "）", null);
        return getByFlowCode(target.getFlowCode());
    }

    /**
     * 停用已发布流程（宜搭版本状态“已停用”）：把定义活动状态置为挂起（activityStatus=0）。
     * WarmFlow 的 InsService.start() 会拒绝从挂起的定义发起新实例；运行中实例不受影响，继续走完。
     * 只有已发布版本能停用；停用后可再启用。
     */
    @Transactional
    public FlowDefinitionDto disableFlow(Long definitionId) {
        Definition target = defService().getById(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        if (!Integer.valueOf(1).equals(target.getIsPublish())) {
            throw new IllegalStateException("只有已发布版本可以停用");
        }
        Definition upd = target;
        upd.setActivityStatus(0);
        defService().updateById(upd);
        logService.log("流程自定义", "停用流程", "FLOW", target.getFlowCode(),
                "停用流程：" + target.getFlowName() + "（版本 " + target.getVersion() + "，不再接受新申请）", null);
        return getByFlowCode(target.getFlowCode());
    }

    /** 重新启用已停用的流程（activityStatus 恢复为 1）。 */
    @Transactional
    public FlowDefinitionDto enableFlow(Long definitionId) {
        Definition target = defService().getById(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        if (!Integer.valueOf(1).equals(target.getIsPublish())) {
            throw new IllegalStateException("只有已发布版本可以启用");
        }
        Definition upd = target;
        upd.setActivityStatus(1);
        defService().updateById(upd);
        logService.log("流程自定义", "启用流程", "FLOW", target.getFlowCode(),
                "启用流程：" + target.getFlowName() + "（版本 " + target.getVersion() + "）", null);
        return getByFlowCode(target.getFlowCode());
    }

    /**
     * 版本状态（宜搭流程版本控制：设计中 / 启用中 / 已停用 / 历史）。
     * DESIGN：草稿（未发布且版本号高于已发布版本）；ENABLED：已发布且激活；
     * DISABLED：已发布但挂起；HISTORY：其余旧版本（已失效 / 被取消发布的旧版）。
     */
    public String versionStateOf(Definition d, List<Definition> all) {
        if (d == null) return "HISTORY";
        int publishedVersion = 0;
        if (all != null) {
            for (Definition x : all) {
                if (Integer.valueOf(1).equals(x.getIsPublish())) {
                    publishedVersion = Math.max(publishedVersion, parseVersion(x.getVersion()));
                }
            }
        }
        if (Integer.valueOf(1).equals(d.getIsPublish())) {
            return Integer.valueOf(0).equals(d.getActivityStatus()) ? "DISABLED" : "ENABLED";
        }
        if (Integer.valueOf(0).equals(d.getIsPublish()) && parseVersion(d.getVersion()) > publishedVersion) {
            return "DESIGN";
        }
        return "HISTORY";
    }

    /** 删除草稿版本（已发布/已失效版本不允许删除；有实例的版本 WarmFlow 会拒绝）。 */
    @Transactional
    public void deleteDraft(Long definitionId) {
        Definition target = defService().getById(definitionId);
        if (target == null) throw new IllegalStateException("流程定义不存在：id=" + definitionId);
        if (Integer.valueOf(1).equals(target.getIsPublish())) {
            throw new IllegalStateException("已发布版本不能删除，请先取消发布");
        }
        boolean ok = defService().removeDef(List.of(definitionId));
        if (!ok) throw new IllegalStateException("删除失败：该版本已有流程实例或不存在");
        logService.log("流程自定义", "删除草稿", "FLOW", target.getFlowCode(),
                "删除流程草稿：" + target.getFlowName() + "（版本 " + target.getVersion() + "）", null);
    }

// ================= 审批发起时调用 =================

/** 发起申请时要写入流程实例的变量（含条件字段 days/hours 与审批人变量）。 */
    /** 发起申请时要写入流程实例的变量（含条件字段 days/hours/subType/dept 与审批人变量）。 */
    public Map<String, Object> buildStartVariables(Approval approval, Map<String, Long> selfSelected,
                                                   long applicantUserId) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("approvalId", approval.getId());
        vars.put("applicantUserId", applicantUserId);
        // 条件字段：四种申请类型都有 days / hours / subType / dept 可用
        vars.put("days", daysOf(approval));
        vars.put("hours", approval.getDurationHours());
        vars.put("subType", approval.getSubType() == null ? "" : approval.getSubType());
        vars.put("dept", approval.getDeptName() == null ? "" : approval.getDeptName());
        // 审批人变量：始终写入（为空时写空字符串，避免引擎把 ${...} 原样当成办理人）
        // 部门负责人变量：申请人本人就是部门负责人时上移给上级（首位 HR，无 HR 时首位 ADMIN），
        // 避免负责人自己批自己的申请（见 effectiveDeptManagerUserId）
        Long mgr = effectiveDeptManagerUserId(approval);
        vars.put("deptManager", mgr == null ? "" : String.valueOf(mgr));
        Long sup = superiorUserId(approval);
        vars.put("superior", sup == null ? "" : String.valueOf(sup));
        // 直属主管：发起人本人是部门负责人时为空（自动跳过，见 README）
        vars.put("directManager", directManagerUserId(approval) == null ? "" : String.valueOf(directManagerUserId(approval)));
        // 部门接口人：本系统无接口人字段，回退为部门负责人（自审时同样上移，见 README）
        vars.put("deptContact", mgr == null ? "" : String.valueOf(mgr));
        // 首位 HR（多级主管第 2 级及以上用）
        Long hr = firstHrUserId();
        vars.put("hrUser", hr == null ? "" : String.valueOf(hr));
        // 系统自动节点（消息/邮件/卡片/数据/脚本/子流程/连接器）的占位变量，解析为空办理人
        vars.put("systemNode", "");
        // 第三方服务审批人：未接入，解析为空
        vars.put("thirdParty", "");
        // 表单内成员字段：本系统申请表单无成员字段，解析为空（节点按 emptyHandler 处理）
        vars.putAll(formFieldVariables(approval.getFlowCode()));
        // 发起人自选变量：全部自选节点先写空字符串，未选人的节点解析为空办理人（按 emptyHandler 处理）；
        // 变量缺失时 WarmFlow 会把 ${...} 原样当成办理人，导致任务卡住（见 README 流程设计器一节）
        for (String key : selfSelectNodes(approval.getFlowCode()).keySet()) {
            vars.put("selfSelected_" + key, "");
        }
        if (selfSelected != null) {
            for (Map.Entry<String, Long> e : selfSelected.entrySet()) {
                if (e.getValue() != null) vars.put("selfSelected_" + e.getKey(), String.valueOf(e.getValue()));
            }
        }
        // 条件模式变量：每个条件模式节点按条件选出审批人，写入 cond_<节点编码>
        vars.putAll(conditionModeVariables(approval.getFlowCode(), approval, vars));
        // 派生条件变量：包容分支多条件组 + 含非 WarmFlow 算子（有值/没有值/等于任意一个等）的条件边
        vars.putAll(inclusiveDerivedVariables(approval.getFlowCode(), vars));
        vars.putAll(derivedConditionVariables(approval.getFlowCode(), vars));
        // 兜底：已发布定义里所有 ${变量} 引用都必须有值（FROM_VARIABLE 等自定义变量名也在内）；
        // 未写入的统一补空字符串，节点按空办理人处理
        for (String name : variableNamesInDefinition(approval.getFlowCode())) {
            vars.putIfAbsent(name, "");
        }
        return vars;
    }

    /** 已发布定义里所有节点 permissionFlag 引用的 ${变量名}（去重）。 */
    private List<String> variableNamesInDefinition(String flowCode) {
        List<String> out = new ArrayList<>();
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) return out;
        Definition def = defService().getAllDataDefinition(published.getId());
        if (def.getNodeList() == null) return out;
        java.util.regex.Matcher m;
        for (Node n : def.getNodeList()) {
            String flag = n.getPermissionFlag();
            if (flag == null) continue;
            m = java.util.regex.Pattern.compile("\\$\\{([^}]+)\\}").matcher(flag);
            while (m.find()) {
                if (!out.contains(m.group(1))) out.add(m.group(1));
            }
        }
        return out;
    }

    /** 表单内成员字段变量：已发布定义里 FORM_FIELD 规则用到的 ${formField_<字段>} 一律写空字符串。 */
    private Map<String, Object> formFieldVariables(String flowCode) {
        Map<String, Object> out = new HashMap<>();
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) return out;
        Definition def = defService().getAllDataDefinition(published.getId());
        if (def.getNodeList() == null) return out;
        for (Node n : def.getNodeList()) {
            String flag = n.getPermissionFlag();
            if (flag != null && flag.startsWith("${formField_") && flag.endsWith("}")) {
                out.put(flag.substring(2, flag.length() - 1), "");
            }
        }
        return out;
    }

    /**
     * 条件模式变量：对已发布定义里每个条件模式任务节点，按条件审批人列表自上而下取第一个满足的；
     * 都不满足时用默认规则；解析为具体办理人 userId（"user:1@@user:2" 形式或空字符串），
     * 写入 cond_<节点编码>，供 permissionFlag ${cond_<节点编码>} 解析。
     * 注意：条件模式只改变审批人，多人审批方式（nodeRatio）仍取节点自身配置。
     */
    private Map<String, Object> conditionModeVariables(String flowCode, Approval approval, Map<String, Object> baseVars) {
        Map<String, Object> out = new HashMap<>();
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) return out;
        Definition def = defService().getAllDataDefinition(published.getId());
        if (def.getNodeList() == null) return out;
        for (Node n : def.getNodeList()) {
            if (n.getNodeType() == null || n.getNodeType() != 1) continue;
            Map<String, String> ext = parseNodeExt(n);
            String mode = ext.get("conditionMode");
            if (mode == null || "FIXED".equals(mode)) continue;
            FlowStepDto step = parseTaskNode(n);
            if (step == null) continue;
            FlowStepDto chosen = null;
            if (step.getConditionApprovers() != null) {
                for (FlowConditionApproverDto ca : step.getConditionApprovers()) {
                    if (evalGroups(ca.getGroups(), baseVars)) {
                        chosen = ca.getStep();
                        break;
                    }
                }
            }
            if (chosen == null) {
                // 默认规则：从 defaultRule 恢复的 step 本身（parseTaskNode 已恢复）
                chosen = step;
            }
            List<String> ids = resolveRuleToUserIds(chosen, approval, baseVars, n.getNodeCode());
            out.put("cond_" + n.getNodeCode(), ids.stream()
                    .map(id -> "user:" + id).collect(Collectors.joining("@@")));
        }
        return out;
    }

    /**
     * 把任意一条审批人规则解析为具体办理人 userId 列表（条件模式、流程预览共用）。
     * MULTI_LEVEL_MANAGER 只取第 1 级（部门负责人；后续各级是链上后续节点，发起时不展开）；
     * FROM_VARIABLE 取流程变量值（"user:1@@user:2" 或纯 id 或逗号分隔）；THIRD_PARTY / FORM_FIELD 为空。
     */
    public List<String> resolveRuleToUserIds(FlowStepDto step, Approval approval, Map<String, Object> variables,
                                             String nodeCode) {
        if (step == null || StrUtil.isBlank(step.getRuleType())) return List.of();
        return switch (step.getRuleType()) {
            case "DEPT_MANAGER", "DEPT_CONTACT" -> {
                Long m = effectiveDeptManagerUserId(approval);
                yield m == null ? List.of() : List.of(String.valueOf(m));
            }
            case "SUPERIOR" -> {
                Long s = superiorUserId(approval);
                yield s == null ? List.of() : List.of(String.valueOf(s));
            }
            case "DIRECT_MANAGER" -> {
                Long d = directManagerUserId(approval);
                yield d == null ? List.of() : List.of(String.valueOf(d));
            }
            case "MULTI_LEVEL_MANAGER" -> {
                Long m = effectiveDeptManagerUserId(approval);
                yield m == null ? List.of() : List.of(String.valueOf(m));
            }
            case "SELF" -> {
                Long me = applicantUserId(approval);
                yield me == null ? List.of() : List.of(String.valueOf(me));
            }
            case "ROLE" -> {
                if (StrUtil.isBlank(step.getRole())) yield List.of();
                Role role;
                try {
                    role = Role.valueOf(step.getRole());
                } catch (IllegalArgumentException e) {
                    yield List.of();
                }
                yield userMapper.findByRole(role).stream()
                        .filter(User::isEnabled).map(u -> String.valueOf(u.getId())).toList();
            }
            case "SPECIFIC_USER", "ANY_ONE", "ALL" -> {
                if (step.getUserIds() == null) yield List.of();
                yield step.getUserIds().stream().filter(Objects::nonNull)
                        .map(String::valueOf).toList();
            }
            case "SELF_SELECT" -> {
                if (variables == null) yield List.of();
                Object v = variables.get("selfSelected_" + nodeCode);
                yield v == null || StrUtil.isBlank(String.valueOf(v))
                        ? List.of() : List.of(String.valueOf(v));
            }
            case "FROM_VARIABLE" -> {
                if (variables == null || StrUtil.isBlank(step.getVariableName())) yield List.of();
                Object v = variables.get(step.getVariableName());
                if (v == null || StrUtil.isBlank(String.valueOf(v))) yield List.of();
                yield Arrays.stream(String.valueOf(v).split("[@,]+"))
                        .map(p -> p.startsWith("user:") ? p.substring("user:".length()) : p)
                        .map(String::trim).filter(p -> !p.isEmpty()).toList();
            }
            default -> List.of();
        };
    }

    /** 申请人的系统用户 id（按 employeeId 关联账号；找不到时按用户名找）。 */
    private Long applicantUserId(Approval approval) {
        User u = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmployeeId, approval.getApplicantId()));
        if (u != null) return u.getId();
        return null;
    }

    /**
     * 派生条件变量：对已发布定义里所有网关节点 ext 中的 derivedConds（{派生变量名: 条件}），
     * 在 Java 里算出是否满足，写入 "true"/"false"；边条件写成 eq@@派生变量|true。
     * 用于 WarmFlow 没有的算子：hasValue / noValue / in / notIn。
     */
    public Map<String, Object> derivedConditionVariables(String flowCode, Map<String, Object> baseVars) {
        Map<String, Object> out = new HashMap<>();
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) return out;
        Definition def = defService().getAllDataDefinition(published.getId());
        if (def.getNodeList() == null) return out;
        for (Node n : def.getNodeList()) {
            if (n.getNodeType() == null || !NodeType.isGateWay(n.getNodeType())) continue;
            Map<String, String> ext = parseNodeExt(n);
            String json = ext.get("derivedConds");
            if (StrUtil.isBlank(json)) continue;
            try {
                Map<String, Map<String, Object>> map = Jsons.read(json,
                        new TypeReference<Map<String, Map<String, Object>>>() {
                        });
                if (map == null) continue;
                for (Map.Entry<String, Map<String, Object>> e : map.entrySet()) {
                    Map<String, Object> c = e.getValue();
                    FlowConditionDto cond = new FlowConditionDto(
                            String.valueOf(c.getOrDefault("field", "")),
                            String.valueOf(c.getOrDefault("op", "")),
                            c.get("value") == null ? "" : String.valueOf(c.get("value")));
                    if (c.get("values") instanceof List<?> vs) {
                        cond.setValues(vs.stream().map(String::valueOf).toList());
                    }
                    out.put(e.getKey(), evalConditionValue(cond, baseVars) ? "true" : "false");
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /**
     * 包容分支多条件组的派生变量：发起时按已发布定义里的 incGroups 配置，
     * 在 Java 里算出每个多条件组是否满足，写入 inc_<网关编码>_b<分支>g<组>（"true"/"false"）。
     * 边条件为 eq@@变量|true。单条件组直接挂在边上，不需要派生变量。
     */
    public Map<String, Object> inclusiveDerivedVariables(String flowCode, Map<String, Object> baseVars) {
        Map<String, Object> out = new HashMap<>();
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) return out;
        Definition def = defService().getAllDataDefinition(published.getId());
        if (def.getNodeList() == null) return out;
        for (Node n : def.getNodeList()) {
            if (n.getNodeType() == null || n.getNodeType() != 5) continue;
            Map<String, List<Map<String, String>>> incGroups = parseIncGroups(n);
            if (incGroups.isEmpty()) continue;
            for (Map.Entry<String, List<Map<String, String>>> e : incGroups.entrySet()) {
                boolean ok = true;
                for (Map<String, String> c : e.getValue()) {
                    FlowConditionDto cond = new FlowConditionDto(c.get("field"), c.get("op"), c.get("value"));
                    if (c.get("values") != null && !c.get("values").isBlank()) {
                        cond.setValues(Arrays.asList(c.get("values").split(",")));
                    }
                    if (!evalConditionValue(cond, baseVars)) {
                        ok = false;
                        break;
                    }
                }
                out.put("inc_" + n.getNodeCode() + "_" + e.getKey(), ok ? "true" : "false");
            }
        }
        return out;
    }

    /**
     * 在 Java 里求一个条件的值（供包容分支派生变量、派生条件变量、流程预览用；
     * 与 WarmFlow 条件策略同义，另支持宜搭的 12 种运算符）。
     * hasValue/noValue：字段非空/为空；in/notIn：字段值在候选值列表中/不在（values 或 value 的逗号分隔）。
     */
    public boolean evalConditionValue(FlowConditionDto c, Map<String, Object> vars) {
        if (c == null || StrUtil.isBlank(c.getField()) || StrUtil.isBlank(c.getOp())) return false;
        Object raw = vars == null ? null : vars.get(c.getField());
        String actual = raw == null ? "" : String.valueOf(raw);
        String expect = c.getValue() == null ? "" : c.getValue();
        switch (c.getOp()) {
            case "hasValue":
                return !actual.isBlank();
            case "noValue":
                return actual.isBlank();
            case "in":
                return inValues(actual, c);
            case "notIn":
                return !inValues(actual, c);
            case "contains":
                return actual.contains(expect);
            case "notContains":
                return !actual.contains(expect);
            default:
                break;
        }
        if ("days".equals(c.getField()) || "hours".equals(c.getField())) {
            double a;
            double b;
            try {
                a = Double.parseDouble(actual);
                b = Double.parseDouble(expect);
            } catch (NumberFormatException e) {
                return false;
            }
            return switch (c.getOp()) {
                case "gt" -> a > b;
                case "ge" -> a >= b;
                case "lt" -> a < b;
                case "le" -> a <= b;
                case "eq" -> a == b;
                case "ne" -> a != b;
                default -> false;
            };
        }
        return switch (c.getOp()) {
            case "eq" -> actual.equals(expect);
            case "ne" -> !actual.equals(expect);
            default -> false;
        };
    }

    private boolean inValues(String actual, FlowConditionDto c) {
        List<String> candidates = new ArrayList<>();
        if (c.getValues() != null) candidates.addAll(c.getValues());
        if (c.getValue() != null && !c.getValue().isBlank()) {
            candidates.addAll(Arrays.asList(c.getValue().split(",")));
        }
        for (String v : candidates) {
            if (v != null && v.trim().equals(actual)) return true;
        }
        return false;
    }

    /** 一个条件组是否满足：组内条件与嵌套组全部为 AND。 */
    public boolean evalGroup(FlowConditionGroupDto g, Map<String, Object> vars) {
        if (g == null) return true;
        if (g.getConditions() != null) {
            for (FlowConditionDto c : g.getConditions()) {
                if (!evalConditionValue(c, vars)) return false;
            }
        }
        if (g.getGroups() != null) {
            for (FlowConditionGroupDto sub : g.getGroups()) {
                if (!evalGroup(sub, vars)) return false;
            }
        }
        return true;
    }

    /** 分支的条件组列表是否满足：组与组之间为 OR（空列表表示默认分支，总是满足）。 */
    public boolean evalGroups(List<FlowConditionGroupDto> groups, Map<String, Object> vars) {
        if (groups == null || groups.isEmpty()) return true;
        for (FlowConditionGroupDto g : groups) {
            if (evalGroup(g, vars)) return true;
        }
        return false;
    }

    /** 把一个条件组（含嵌套组）展平为 AND 条件列表（构建 AND 嵌套网关链时用；AND 可结合，语义不变）。 */
    public List<FlowConditionDto> flattenConditions(FlowConditionGroupDto g) {
        List<FlowConditionDto> out = new ArrayList<>();
        if (g == null) return out;
        if (g.getConditions() != null) out.addAll(g.getConditions());
        if (g.getGroups() != null) {
            for (FlowConditionGroupDto sub : g.getGroups()) out.addAll(flattenConditions(sub));
        }
        return out;
    }

    /** 直属主管 userId：部门负责人；申请人本人就是负责人时返回 null（节点自动跳过）。 */
    public Long directManagerUserId(Approval approval) {
        Long mgr = permissionHandler.deptManagerUserId(approval.getDeptName());
        if (mgr == null) return null;
        User applicantUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmployeeId, approval.getApplicantId()));
        if (applicantUser != null && mgr.equals(applicantUser.getId())) return null;
        return mgr;
    }

    /** 从包容网关节点的 ext 解析 incGroups（key 为 b<分支>g<组>，value 为该组的条件列表）。 */
    public Map<String, List<Map<String, String>>> parseIncGroups(Node node) {
        Map<String, String> ext = parseNodeExt(node);
        String json = ext.get("incGroups");
        if (StrUtil.isBlank(json)) return Map.of();
        try {
            Map<String, List<Map<String, String>>> map = Jsons.read(json,
                    new TypeReference<Map<String, List<Map<String, String>>>>() {
                    });
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

public double daysOf(Approval approval) {
if ("MAKEUP".equals(approval.getType())) {
if (approval.getMakeupDate() == null) return 0;
long d = ChronoUnit.DAYS.between(approval.getMakeupDate(), LocalDate.now());
return Math.max(0, d);
}
return approval.getDurationHours() / 8.0;
}

/** 解析某个审批节点的办理人 userId（字符串形式，供 FlowParams.nextHandler 与校验用）。 */
public List<String> resolveStepHandlers(FlowStepDto step, Approval approval, Map<String, Object> variables,
String nodeCode) {
if (step == null || StrUtil.isBlank(step.getRuleType())) return List.of();
// 依次办理：当前环节只有链首一人
if ("SEQUENTIAL".equals(step.getMultiMode()) && step.getUserIds() != null && !step.getUserIds().isEmpty()) {
return List.of(String.valueOf(step.getUserIds().get(0)));
}
return resolveRuleToUserIds(step, approval, variables, nodeCode);
}

/** 申请人上级 userId：本部门负责人；申请人本人就是负责人时，为首位在用 HR，无 HR 时首位在用 ADMIN。 */
public Long superiorUserId(Approval approval) {
Long mgr = permissionHandler.deptManagerUserId(approval.getDeptName());
if (mgr!= null) {
// 申请人本人就是部门负责人 → 上级为 HR（无 HR 时为 ADMIN）
User applicantUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
.eq(User::getEmployeeId, approval.getApplicantId()));
if (applicantUser!= null && mgr.equals(applicantUser.getId())) {
Long hr = firstHrUserId();
return hr != null ? hr : firstAdminUserId();
}
return mgr;
}
Long hr = firstHrUserId();
return hr != null ? hr : firstAdminUserId();
}

/**
 * 部门负责人（申请人自审时上移）：平时返回本部门负责人；申请人本人就是部门负责人时，
 * 返回其上级——首位在用 HR，无 HR 时首位在用 ADMIN。DEPT_MANAGER / DEPT_CONTACT /
 * 多级主管第 1 级与 ${deptManager} / ${deptContact} 流程变量都走这里，
 * 保证部门负责人提交的申请第 1 步不会回到自己手里（见 README“部门负责人自审上移”）。
 * 注意：直属主管（DIRECT_MANAGER）不走这里，申请人是负责人时它直接返回 null（节点自动跳过）。
 */
public Long effectiveDeptManagerUserId(Approval approval) {
    Long mgr = permissionHandler.deptManagerUserId(approval.getDeptName());
    if (mgr == null) return null;
    User applicantUser = userMapper.selectOne(new LambdaQueryWrapper<User>()
            .eq(User::getEmployeeId, approval.getApplicantId()));
    if (applicantUser != null && mgr.equals(applicantUser.getId())) {
        Long hr = firstHrUserId();
        return hr != null ? hr : firstAdminUserId();
    }
    return mgr;
}

private Long firstAdminUserId() {
return userMapper.findByRole(Role.ADMIN).stream()
.filter(User::isEnabled)
.sorted(Comparator.comparing(User::getId))
.map(User::getId).findFirst().orElse(null);
}

private Long firstHrUserId() {
return userMapper.findByRole(Role.HR).stream()
.filter(User::isEnabled)
.sorted(Comparator.comparing(User::getId))
.map(User::getId).findFirst().orElse(null);
}

    /**
     * 发起时解析第一个审批节点（可能多个：并行/包容分支在开始处会同时产生多个首任务）。
     * 沿开始节点走网关条件，找到第一个任务节点集合。
     * 注意：不传 nextHandler——引擎按各任务节点自己的 permissionFlag + 流程变量解析办理人，
     * nextHandler 会被应用到全部首任务上，并行分支下会错。办理人为空的节点不抛错，
     * 由审批服务层的自动推进按 emptyHandler（SKIP/TO_ADMIN）处理。
     */
    public List<FirstTask> resolveFirstTasks(String flowCode, Approval approval, Map<String, Object> variables) {
        Definition published = defService().getPublishByFlowCode(flowCode);
        if (published == null) throw new IllegalStateException("流程未发布，无法提交申请：" + flowCode);
        Definition def = defService().getAllDataDefinition(published.getId());
        Map<String, Node> byCode = byCodeOf(def);
        List<Node> firsts = new ArrayList<>();
        collectFirstTasks(byCode.get("start"), byCode, variables, firsts, new HashSet<>());
        if (firsts.isEmpty()) {
            throw new IllegalStateException("流程定义没有可执行的第一个审批节点，请检查流程定义");
        }
        List<FirstTask> result = new ArrayList<>();
        for (Node n : firsts) {
            FirstTask ft = new FirstTask();
            ft.nodeCode = n.getNodeCode();
            ft.nodeName = n.getNodeName();
            ft.step = parseTaskNode(n);
            ft.handlerUserIds = resolveStepHandlers(ft.step, approval, variables, n.getNodeCode());
            result.add(ft);
        }
        return result;
    }

    /** 从某节点出发收集首批任务节点（穿过网关；并行取全部分支，包容取匹配分支，互斥取命中分支）。 */
    private void collectFirstTasks(Node cur, Map<String, Node> byCode, Map<String, Object> variables,
                                   List<Node> out, Set<String> visited) {
        if (cur == null || !visited.add(cur.getNodeCode())) return;
        if (cur.getNodeType() != null && cur.getNodeType() == 1) {
            out.add(cur);
            return;
        }
        if (cur.getNodeType() != null && cur.getNodeType() == 2) return;
        List<Skip> skips = cur.getSkipList();
        if (skips == null || skips.isEmpty()) return;
        if (NodeType.isGateWaySerial(cur.getNodeType())) {
            Skip chosen = null;
            for (Skip s : skips) {
                if (StrUtil.isNotBlank(s.getSkipCondition())) {
                    if (ExpressionUtil.evalCondition(s.getSkipCondition(), variables)) {
                        chosen = s;
                        break;
                    }
                } else if (chosen == null) {
                    chosen = s;
                }
            }
            if (chosen != null) collectFirstTasks(byCode.get(chosen.getNextNodeCode()), byCode, variables, out, visited);
        } else if (NodeType.isGateWayParallel(cur.getNodeType())) {
            for (Skip s : skips) collectFirstTasks(byCode.get(s.getNextNodeCode()), byCode, variables, out, visited);
        } else if (NodeType.isGateWayInclusive(cur.getNodeType())) {
            for (Skip s : skips) {
                if (StrUtil.isBlank(s.getSkipCondition())
                        || ExpressionUtil.evalCondition(s.getSkipCondition(), variables)) {
                    collectFirstTasks(byCode.get(s.getNextNodeCode()), byCode, variables, out, visited);
                }
            }
        } else {
            // 开始节点：走 PASS 跳转
            String target = passTarget(cur);
            if (target != null) collectFirstTasks(byCode.get(target), byCode, variables, out, visited);
        }
    }

    /** 发起时第一个任务节点的信息。 */
    public static class FirstTask {
        public String nodeCode;
        public String nodeName;
        public FlowStepDto step;
        public List<String> handlerUserIds;
    }

/** 发起时校验：流程里所有“发起人自选”节点都必须在提交时选了人。 */
public void validateSelfSelect(String flowCode, Map<String, Long> selfSelected) {
Map<String, String> required = selfSelectNodes(flowCode);
if (required.isEmpty()) return;
Definition published = defService().getPublishByFlowCode(flowCode);
FlowDefinitionDto dto = published == null ? null
: toDto(defService().getAllDataDefinition(published.getId()));
List<String> missing = new ArrayList<>();
for (Map.Entry<String, String> e: required.entrySet()) {
if (selfSelected == null || selfSelected.get(e.getKey()) == null) {
// 允许空办理人提交的节点可不选人（运行时按空办理人处理：SKIP 自动通过或转交管理员）
if (dto != null && isAllowEmptySubmit(dto.getSteps(), e.getKey())) continue;
missing.add(e.getValue());
}
}
if (!missing.isEmpty()) {
throw new IllegalStateException("以下自选节点未选择审批人：" + String.join("、", missing));
}
}

/** 某节点是否允许空办理人提交（递归查分支内节点）。 */
private boolean isAllowEmptySubmit(List<FlowStepDto> steps, String nodeCode) {
if (steps == null) return false;
for (FlowStepDto s: steps) {
if (nodeCode.equals(s.getNodeCode())) return Boolean.TRUE.equals(s.getAllowEmptySubmit());
if (s.getBranches()!= null) {
for (FlowBranchDto b: s.getBranches()) {
if (isAllowEmptySubmit(b.getNodes(), nodeCode)) return true;
}
}
}
return false;
}

/** 某流程定义里全部“发起人自选”节点的编码 → 节点名（前端提交表单据此渲染选人框）。 */
public Map<String, String> selfSelectNodes(String flowCode) {
Definition published = defService().getPublishByFlowCode(flowCode);
if (published == null) return Map.of();
Definition def = defService().getAllDataDefinition(published.getId());
Map<String, String> result = new LinkedHashMap<>();
for (Node n: def.getNodeList()) {
if (n.getNodeType()!= null && n.getNodeType() == 1
&& n.getPermissionFlag()!= null && n.getPermissionFlag().startsWith("${selfSelected_")) {
result.put(n.getNodeCode(), n.getNodeName());
}
}
// 条件模式节点：默认规则是发起人自选时，也要在提交时选人（键为节点编码）
for (Node n: def.getNodeList()) {
if (n.getNodeType()!= null && n.getNodeType() == 1) {
Map<String, String> ext = parseNodeExt(n);
if (ext.containsKey("conditionMode")) {
String defJson = ext.get("defaultRule");
if (StrUtil.isNotBlank(defJson)) {
Map<String, Object> defRule = Jsons.read(defJson, new TypeReference<Map<String, Object>>() {
});
if (defRule != null && "SELF_SELECT".equals(defRule.get("ruleType"))) {
result.put(n.getNodeCode(), n.getNodeName());
}
}
}
}
}
return result;
}

/** 发起时第一个节点的信息。 */
    /** 某申请单当前实例所属定义的指定节点步骤（按节点编码找，含条件分支内节点）。 */
    public FlowStepDto findStepByNodeCode(Approval approval, String nodeCode) {
        Definition def = definitionOfInstance(approval);
        if (def == null || nodeCode == null) return null;
        return findStep(toDto(def).getSteps(), nodeCode);
    }

    private FlowStepDto findStep(List<FlowStepDto> steps, String nodeCode) {
        if (steps == null) return null;
        for (FlowStepDto s : steps) {
            if (("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind()))
                    && nodeCode.equals(s.getNodeCode())) return s;
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) {
                    FlowStepDto found = findStep(b.getNodes(), nodeCode);
                    if (found != null) return found;
                }
            }
        }
        return null;
    }

    /**
     * 判断某任务节点是不是链路上的最后一个审批节点（其后没有任何审批节点）。
     * 办理人节点不算审批节点（直接穿过）；用于“最后一步批准请假前校验年假余额”：
     * 沿 PASS 跳转与网关各边向前走，任何一条路遇到审批节点即返回 false，
     * 只有全部通向 end 才返回 true。
     */
    public boolean isLastApproverNode(Approval approval, String nodeCode) {
        Definition def = definitionOfInstance(approval);
        if (def == null || nodeCode == null) return false;
        Map<String, Node> byCode = byCodeOf(def);
        Set<String> handlerCodes = new HashSet<>();
        for (Node n : byCode.values()) {
            if (n.getNodeType() != null && n.getNodeType() == 1
                    && "HANDLER".equals(parseNodeExt(n).get("kind"))) {
                handlerCodes.add(n.getNodeCode());
            }
        }
        Node node = byCode.get(nodeCode);
        if (node == null) return false;
        return allPathsEndWithoutApprover(node, byCode, handlerCodes, new HashSet<>());
    }

    private boolean allPathsEndWithoutApprover(Node node, Map<String, Node> byCode,
                                               Set<String> handlerCodes, Set<String> visited) {
        if (node.getSkipList() == null || node.getSkipList().isEmpty()) return true;
        for (Skip s : node.getSkipList()) {
            String next = s.getNextNodeCode();
            if ("end".equals(next)) continue;
            Node n = byCode.get(next);
            if (n == null) continue;
            if (n.getNodeType() != null && n.getNodeType() == 1 && !handlerCodes.contains(next)) return false;
            if (!visited.add(next)) continue;
            if (!allPathsEndWithoutApprover(n, byCode, handlerCodes, visited)) return false;
        }
        return true;
    }


// ================= 抄送 =================

/** 抄送配置条目（存在定义 ext 里）。 */
public static class CcEntry {
public String name;
public List<Long> userIds;
/** 触发位置：start（提交时）/ 某审批节点编码（该节点完成后）/ end（流程结束时） */
public String after;
}

/** 从定义 ext 解析抄送配置。 */
public List<CcEntry> parseCcList(Definition def) {
if (def == null || StrUtil.isBlank(def.getExt())) return List.of();
try {
Map<String, Object> ext = Jsons.read(def.getExt(),
new TypeReference<Map<String, Object>>() {
});
if (ext == null) return List.of();
Object cc = ext.get("cc");
if (cc == null) return List.of();
String ccJson = Jsons.write(cc);
return Jsons.read(ccJson, new TypeReference<List<CcEntry>>() {
});
} catch (Exception e) {
return List.of();
}
}

/** 流程提交时：触发 after=start 的抄送。 */
public void notifyCcOnSubmit(Approval approval) {
Definition def = definitionOfInstance(approval);
if (def == null) return;
notifyCc(approval, def, "start");
}

/** 某审批节点完成后：触发 after=该节点编码的抄送。 */
public void notifyCcAfterNode(Approval approval, String completedNodeCode) {
Definition def = definitionOfInstance(approval);
if (def == null) return;
notifyCc(approval, def, completedNodeCode);
}

/** 流程结束时：触发 after=end 的抄送。 */
public void notifyCcAtEnd(Approval approval) {
Definition def = definitionOfInstance(approval);
if (def == null) return;
notifyCc(approval, def, "end");
}

private Definition definitionOfInstance(Approval approval) {
if (approval == null || approval.getFlowInstanceId() == null) return null;
try {
org.dromara.warm.flow.core.entity.Instance inst =
FlowEngine.insService().getById(approval.getFlowInstanceId());
if (inst == null) return null;
return defService().getAllDataDefinition(inst.getDefinitionId());
} catch (Exception e) {
return null;
}
}

/** 某申请单所属流程定义（供审批服务/超时检查用）。 */
public Definition definitionOfApproval(Approval approval) {
    return definitionOfInstance(approval);
}

    /**
     * 把驳回回退节点 / 超时跳转节点里的前端步骤 id 换成目标步骤的 nodeCode。
     * 已是 nodeCode 的值原样保留；指向不存在的步骤时报错（保存时即发现，不留到运行时）。
     */
    private void normalizeNodeCodeRefs(List<FlowStepDto> steps, Map<String, FlowStepDto> stepsById,
                                       CodeAssigner assigner) {
        if (steps == null) return;
        for (FlowStepDto s : steps) {
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) normalizeNodeCodeRefs(b.getNodes(), stepsById, assigner);
            }
            if (!"APPROVER".equals(s.getKind()) && !"HANDLER".equals(s.getKind())) continue;
            if (s.getRejectConfig() != null && StrUtil.isNotBlank(s.getRejectConfig().getRollbackNodeCode())) {
                s.getRejectConfig().setRollbackNodeCode(
                        toNodeCode(s.getRejectConfig().getRollbackNodeCode(), stepsById, assigner, "驳回回退"));
            }
            if (s.getAdvanced() != null && s.getAdvanced().getTimeout() != null
                    && StrUtil.isNotBlank(s.getAdvanced().getTimeout().getJumpNodeCode())) {
                s.getAdvanced().getTimeout().setJumpNodeCode(
                        toNodeCode(s.getAdvanced().getTimeout().getJumpNodeCode(), stepsById, assigner, "超时跳转"));
            }
        }
    }

    private String toNodeCode(String ref, Map<String, FlowStepDto> stepsById, CodeAssigner assigner, String label) {
        FlowStepDto target = stepsById.get(ref);
        if (target == null) {
            // 已是 nodeCode 或指向已发布节点的编码：原样保留（运行时 resolveNodeCode 再校验）
            return ref;
        }
        String code = assigner.nodeCodes.get(target);
        if (code == null) {
            throw new IllegalStateException(label + "目标节点不是审批/办理节点：" + ref);
        }
        return code;
    }

    /**
     * 回退/跳转目标解析：保存时已把前端步骤 id 归一化为 nodeCode；运行时校验目标节点确实存在于实例定义里。
     */
    public String resolveNodeCode(Approval approval, String codeOrId) {
        if (StrUtil.isBlank(codeOrId)) throw new IllegalStateException("未指定目标节点");
        Definition def = definitionOfInstance(approval);
        if (def != null && def.getNodeList() != null) {
            for (Node n : def.getNodeList()) {
                if (codeOrId.equals(n.getNodeCode())) return codeOrId;
            }
        }
        throw new IllegalStateException("目标节点不存在：" + codeOrId);
    }

/** 某申请单所属流程定义的自动审批规则（发起人合并/相邻合并/去重）。 */
public FlowAutoApprovalDto autoApprovalOf(Approval approval) {
    Definition def = definitionOfInstance(approval);
    if (def == null) return null;
    return toDto(def).getAutoApproval();
}

/**
 * 某申请单所属流程定义的加班转换方式（流程级覆盖）：
 * AUTO_COMP_OFF / AUTO_WORK_HOURS / MANUAL / FOLLOW（跟随考勤组策略）；
 * 未配置返回 null（调用方按“跟随考勤组策略”处理）。
 */
public String overtimeConvertModeOf(Approval approval) {
    Definition def = definitionOfInstance(approval);
    if (def == null) return null;
    String mode = toDto(def).getOvertimeConvertMode();
    return StrUtil.isBlank(mode) ? null : mode;
}

/** 某流程已发布版本的发起节点配置（发起权限用）。 */
public FlowInitiatorDto initiatorConfigOf(String flowCode) {
    Definition published = defService().getPublishByFlowCode(flowCode);
    if (published == null) return null;
    return toDto(defService().getAllDataDefinition(published.getId())).getInitiatorConfig();
}

/** 某流程已发布版本的发起人字段权限（提交表单用）。 */
public List<FlowFieldPermissionDto> initiatorFieldPermissions(String flowCode) {
    FlowInitiatorDto cfg = initiatorConfigOf(flowCode);
    if (cfg == null || cfg.getFieldPermissions() == null) return List.of();
    return cfg.getFieldPermissions();
}

/** 某任务节点的字段权限（审批表单用；自动节点/无配置时返回空列表=不限制）。 */
public List<FlowFieldPermissionDto> fieldPermissionsForTask(Approval approval, String nodeCode) {
    FlowStepDto step = findAnyStepByNodeCode(approval, nodeCode);
    if (step == null || step.getFieldPermissions() == null) return List.of();
    return step.getFieldPermissions();
}

/** 某申请单所属定义里的任意步骤（含自动节点），按节点编码找。 */
public FlowStepDto findAnyStepByNodeCode(Approval approval, String nodeCode) {
    Definition def = definitionOfInstance(approval);
    if (def == null || nodeCode == null) return null;
    return findAnyStep(toDto(def).getSteps(), nodeCode);
}

private FlowStepDto findAnyStep(List<FlowStepDto> steps, String nodeCode) {
    if (steps == null) return null;
    for (FlowStepDto s : steps) {
        if (nodeCode.equals(s.getNodeCode())) return s;
        if (s.getBranches() != null) {
            for (FlowBranchDto b : s.getBranches()) {
                FlowStepDto found = findAnyStep(b.getNodes(), nodeCode);
                if (found != null) return found;
            }
        }
    }
    return null;
}

// ================= 流程预览 =================

/** 设计器脚本测试运行：校验脚本语法并用示例输入执行，返回 output 变量或错误信息。 */
public Map<String, Object> testScript(String script, Map<String, Object> input) {
    if (StrUtil.isBlank(script)) return Map.of("ok", false, "error", "脚本为空");
    String err = FlowScriptEvaluator.validate(script);
    if (err != null) return Map.of("ok", false, "error", err);
    try {
        Map<String, Object> outputs = FlowScriptEvaluator.eval(script, input == null ? Map.of() : input);
        return Map.of("ok", true, "outputs", outputs == null ? Map.of() : outputs);
    } catch (Exception e) {
        return Map.of("ok", false, "error", e.getMessage());
    }
}

/**
 * 流程预览：按当前申请人（或给定示例值）解析已发布流程，返回每一步的办理人与分支命中情况。
 * days/hours/subType/dept 为空时用当前申请人的真实数据（部门取账号部门，天数按 1 天/8 小时）。
 * 抄送人不出现在预览里（宜搭提交预览只显示发起人、审批人、执行人）。
 */
public Map<String, Object> preview(String flowCode, Double sampleDays, Double sampleHours,
                                   String sampleSubType, String sampleDept, Long applicantUserId) {
    Definition published = defService().getPublishByFlowCode(flowCode);
    if (published == null) throw new IllegalStateException("流程未发布，无法预览：" + flowCode);
    Definition def = defService().getAllDataDefinition(published.getId());
    FlowDefinitionDto dto = toDto(def);
    User applicantUser = applicantUserId == null ? null : userMapper.selectById(applicantUserId);
    Approval sample = new Approval();
    sample.setId(0L);
    sample.setType(typeOf(flowCode));
    sample.setSubType(sampleSubType == null ? "" : sampleSubType);
    sample.setDeptName(sampleDept != null ? sampleDept
            : (applicantUser == null ? "" : (applicantUser.getDepartment() == null ? "" : applicantUser.getDepartment())));
    sample.setDurationHours(sampleHours == null ? 8 : sampleHours);
    sample.setFlowCode(flowCode);
    if (applicantUser != null) sample.setApplicantId(applicantUser.getEmployeeId());
    if ("MAKEUP".equals(sample.getType()) && sampleDays != null) {
        sample.setMakeupDate(LocalDate.now().minusDays(sampleDays.longValue()));
    }
    Map<String, Object> vars = buildStartVariables(sample, Map.of(), applicantUserId == null ? 0L : applicantUserId);
    if (sampleDays != null) vars.put("days", sampleDays);
    if (sampleHours != null) vars.put("hours", sampleHours);
    // 示例值覆盖后，派生条件变量要按覆盖后的值重算
    vars.putAll(inclusiveDerivedVariables(flowCode, vars));
    vars.putAll(derivedConditionVariables(flowCode, vars));
    List<Map<String, Object>> steps = new ArrayList<>();
    for (FlowStepDto s : dto.getSteps()) {
        if ("CC".equals(s.getKind())) continue;
        steps.add(previewStep(s, sample, vars));
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("flowCode", flowCode);
    result.put("flowName", dto.getFlowName());
    result.put("versionState", dto.getVersionState());
    result.put("initiatorFieldPermissions", initiatorFieldPermissions(flowCode));
    result.put("steps", steps);
    return result;
}

private Map<String, Object> previewStep(FlowStepDto s, Approval sample, Map<String, Object> vars) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("id", s.getId());
    row.put("name", s.getName());
    row.put("kind", s.getKind());
    if (s.getBranches() != null) {
        List<Map<String, Object>> branches = new ArrayList<>();
        boolean firstMatchedDone = false;
        for (FlowBranchDto b : s.getBranches()) {
            Map<String, Object> br = new LinkedHashMap<>();
            br.put("name", b.getName());
            boolean matched;
            if ("PARALLEL".equals(s.getKind())) {
                matched = true;
            } else if ("INCLUSIVE".equals(s.getKind())) {
                matched = evalGroups(b.getGroups(), vars);
            } else {
                // 条件/路由分支：只取第一个满足的分支
                matched = !firstMatchedDone && evalGroups(b.getGroups(), vars);
                if (matched) firstMatchedDone = true;
            }
            br.put("matched", matched);
            List<Map<String, Object>> nodes = new ArrayList<>();
            for (FlowStepDto n : b.getNodes() == null ? List.<FlowStepDto>of() : b.getNodes()) {
                if ("CC".equals(n.getKind())) continue;
                nodes.add(previewStep(n, sample, vars));
            }
            br.put("nodes", nodes);
            branches.add(br);
        }
        row.put("branches", branches);
        return row;
    }
    if (isAutoKind(s.getKind())) {
        row.put("summary", autoNodeSummary(s));
        row.put("handlers", List.of());
        return row;
    }
    List<String> ids = resolveRuleToUserIds(s, sample, vars, s.getNodeCode());
    // 条件模式节点：办理人取 cond 变量解析结果
    if (s.getConditionMode() != null && !"FIXED".equals(s.getConditionMode())) {
        Object v = vars.get("cond_" + s.getNodeCode());
        if (v != null && !StrUtil.isBlank(String.valueOf(v))) {
            ids = Arrays.stream(String.valueOf(v).split("@@"))
                    .map(p -> p.startsWith("user:") ? p.substring("user:".length()) : p)
                    .filter(p -> !p.isBlank()).toList();
        } else {
            ids = List.of();
        }
    }
    List<Map<String, Object>> handlers = new ArrayList<>();
    for (String id : ids) {
        try {
            User u = userMapper.selectById(Long.valueOf(id));
            if (u != null) {
                handlers.add(Map.of("userId", u.getId(),
                        "name", StrUtil.isBlank(u.getDisplayName()) ? u.getUsername() : u.getDisplayName()));
            }
        } catch (NumberFormatException ignored) {
        }
    }
    row.put("handlers", handlers);
    row.put("multiMode", s.getMultiMode());
    row.put("approvalType", s.getApprovalType());
    row.put("ruleText", previewRuleText(s));
    return row;
}

/** 自动节点的预览摘要（不产生办理人）。 */
private String autoNodeSummary(FlowStepDto s) {
    return switch (s.getKind()) {
        case "MESSAGE" -> "发送站内通知";
        case "EMAIL" -> "发送邮件（未配发件服务时只记日志）";
        case "CARD" -> "发送流程卡片";
        case "DATA" -> "数据操作：" + (s.getData() == null ? "" : s.getData().getOperation());
        case "SCRIPT" -> "执行脚本";
        case "SUBFLOW" -> "触发子流程：" + (s.getSubflow() == null ? "" : s.getSubflow().getTargetFlowCode());
        case "CONNECTOR" -> "连接器调用（未接入，跳过）";
        default -> "";
    };
}

private String previewRuleText(FlowStepDto s) {
    return switch (s.getRuleType() == null ? "" : s.getRuleType()) {
        case "SPECIFIC_USER" -> "指定成员";
        case "ROLE" -> "角色：" + s.getRole();
        case "DEPT_MANAGER" -> "本部门负责人";
        case "MULTI_LEVEL_MANAGER" -> "多级主管（" + s.getDeptLevel() + " 级）";
        case "DIRECT_MANAGER" -> "直属主管";
        case "DEPT_CONTACT" -> "指定部门接口人";
        case "SUPERIOR" -> "申请人上级";
        case "SELF" -> "发起人本人";
        case "SELF_SELECT" -> "发起人自选";
        case "FORM_FIELD" -> "表单内成员字段";
        case "FROM_VARIABLE" -> "从流程变量获取";
        case "THIRD_PARTY" -> "第三方服务";
        case "ANY_ONE" -> "任意一人";
        case "ALL" -> "全部人员";
        default -> "";
    };
}

private void notifyCc(Approval approval, Definition def, String after) {
for (CcEntry cc: parseCcList(def)) {
if (!after.equals(cc.after)) continue;
if (cc.userIds == null || cc.userIds.isEmpty()) continue;
String names = cc.userIds.stream()
.map(id -> userMapper.selectById(id))
.filter(Objects::nonNull)
.map(u -> StrUtil.isBlank(u.getDisplayName())? u.getUsername(): u.getDisplayName())
.collect(Collectors.joining("、"));
if (StrUtil.isBlank(names)) continue;
logService.log("审批", "抄送通知", "APPROVAL", String.valueOf(approval.getId()),
"抄送：" + names, approval.getDeptName());
}
}

/** 详情接口用：该申请单所属流程定义的抄送节点（解析姓名后返回）。 */
public List<Map<String, Object>> ccNodesOf(Approval approval) {
Definition def = definitionOfInstance(approval);
if (def == null) return List.of();
Map<String, Node> byCode = byCodeOf(def);
List<Map<String, Object>> result = new ArrayList<>();
for (CcEntry cc: parseCcList(def)) {
Map<String, Object> row = new LinkedHashMap<>();
row.put("name", cc.name);
row.put("after", cc.after);
String afterName = "start".equals(cc.after)? "提交申请"
: "end".equals(cc.after)? "流程结束"
: (byCode.get(cc.after) == null? cc.after: byCode.get(cc.after).getNodeName());
row.put("afterName", afterName);
String names = cc.userIds == null? "": cc.userIds.stream()
.map(id -> userMapper.selectById(id))
.filter(Objects::nonNull)
.map(u -> StrUtil.isBlank(u.getDisplayName())? u.getUsername(): u.getDisplayName())
.collect(Collectors.joining("、"));
row.put("userNames", names);
result.add(row);
}
return result;
}

// ================= 校验 =================

private void requireKnownFlowCode(String flowCode) {
if (!allFlowCodes().contains(flowCode)) {
throw new IllegalStateException("未知的流程编码：" + flowCode
+ "（仅支持固定流程与假期类型配置的流程编码）");
}
}

    private void validateSteps(List<FlowStepDto> steps) {
        if (steps == null || steps.isEmpty()) {
            throw new IllegalStateException("流程至少要有一个审批人节点");
        }
        validateStepList(steps, true);
        if (countApprovers(steps) < 1) {
            throw new IllegalStateException("流程至少要有一个审批人节点");
        }
        validateRouteTargets(steps);
        // 节点数量上限 100（宜搭计数：开始 1 + 结束 1 + 任务/自动/抄送节点各 1 + 条件/路由分支 1 + 并行/包容分支 2）
        int total = countNodes(steps);
        if (total > 100) {
            throw new IllegalStateException("流程节点数量超过上限 100 个（当前 " + total + " 个）");
        }
        // 子流程限制（与宜搭一致）：单个父流程最多 3 个子流程节点
        int subflows = countKind(steps, "SUBFLOW");
        if (subflows > 3) {
            throw new IllegalStateException("单个流程最多配置 3 个子流程节点（当前 " + subflows + " 个）");
        }
        // 子流程嵌套最多 2 层：目标流程已发布定义里不能再含子流程节点
        validateSubflowNesting(steps);
    }

    /** 子流程目标已发布时，目标流程里不能再含子流程节点（嵌套最多 2 层）；目标尚未发布时跳过检查。 */
    private void validateSubflowNesting(List<FlowStepDto> steps) {
        if (steps == null) return;
        for (FlowStepDto s : steps) {
            if ("SUBFLOW".equals(s.getKind()) && s.getSubflow() != null
                    && StrUtil.isNotBlank(s.getSubflow().getTargetFlowCode())) {
                Definition target = defService().getPublishByFlowCode(s.getSubflow().getTargetFlowCode());
                if (target != null) {
                    Definition full = defService().getAllDataDefinition(target.getId());
                    if (full != null && countKind(toDto(full).getSteps(), "SUBFLOW") > 0) {
                        throw new IllegalStateException("子流程节点【" + s.getName() + "】的目标流程里不能再含子流程节点（嵌套最多 2 层）");
                    }
                }
            }
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) validateSubflowNesting(b.getNodes());
            }
        }
    }

    /** 宜搭口径的节点总数：开始 1 + 结束 1 + 各节点（分支内也算）+ 条件/路由 1 + 并行/包容 2。 */
    private int countNodes(List<FlowStepDto> steps) {
        int n = 2; // 开始 + 结束
        if (steps == null) return n;
        for (FlowStepDto s : steps) {
            switch (s.getKind()) {
                case "CONDITION", "ROUTE" -> n += 1;
                case "PARALLEL", "INCLUSIVE" -> n += 2;
                default -> n += 1;
            }
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) n += countNodes(b.getNodes()) - 2;
            }
        }
        return n;
    }

    /** 统计某种 kind 的节点数（含分支内）。 */
    private int countKind(List<FlowStepDto> steps, String kind) {
        int n = 0;
        if (steps == null) return 0;
        for (FlowStepDto s : steps) {
            if (kind.equals(s.getKind())) n++;
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) n += countKind(b.getNodes(), kind);
            }
        }
        return n;
    }

    /** 路由分支的目标校验：目标必须是本层之后的一个审批/办理步骤。 */
    private void validateRouteTargets(List<FlowStepDto> steps) {
        Map<String, Integer> posById = new HashMap<>();
        Map<String, FlowStepDto> stepById = new HashMap<>();
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).getId() != null) {
                posById.put(steps.get(i).getId(), i);
                stepById.put(steps.get(i).getId(), steps.get(i));
            }
        }
        for (int i = 0; i < steps.size(); i++) {
            FlowStepDto s = steps.get(i);
            if (!"ROUTE".equals(s.getKind()) || s.getBranches() == null) continue;
            for (FlowBranchDto b : s.getBranches()) {
                if (b.getGroups() == null || b.getGroups().isEmpty()) continue;
                if (StrUtil.isBlank(b.getTargetStepId())) {
                    throw new IllegalStateException("路由分支【" + b.getName() + "】未选择跳转目标节点");
                }
                Integer pos = posById.get(b.getTargetStepId());
                if (pos == null) {
                    throw new IllegalStateException("路由分支【" + b.getName() + "】的目标节点不存在");
                }
                if (pos <= i) {
                    throw new IllegalStateException("路由分支【" + b.getName() + "】只能跳转到后面的节点");
                }
                String kind = stepById.get(b.getTargetStepId()).getKind();
                if (!"APPROVER".equals(kind) && !"HANDLER".equals(kind)) {
                    throw new IllegalStateException("路由分支【" + b.getName() + "】的目标必须是审批人或办理人节点");
                }
            }
        }
    }

    private void validateStepList(List<FlowStepDto> steps, boolean topLevel) {
        for (FlowStepDto s : steps) {
            if (s == null || StrUtil.isBlank(s.getKind())) {
                throw new IllegalStateException("步骤类型不能为空");
            }
            switch (s.getKind()) {
                case "APPROVER" -> validateTaskNode(s, true);
                case "HANDLER" -> validateTaskNode(s, false);
                case "CC" -> {
                    if (StrUtil.isBlank(s.getName())) s.setName("抄送人");
                    if (s.getUserIds() == null || s.getUserIds().isEmpty()) {
                        throw new IllegalStateException("抄送人节点【" + s.getName() + "】至少选择一人");
                    }
                }
                case "CONDITION" -> {
                    if (!topLevel) {
                        throw new IllegalStateException("分支内不支持再嵌套分支节点");
                    }
                    if (s.getBranches() == null || s.getBranches().isEmpty()) {
                        throw new IllegalStateException("条件分支至少要有一个分支");
                    }
                    int defaults = 0;
                    for (FlowBranchDto b : s.getBranches()) {
                        if (StrUtil.isBlank(b.getName())) b.setName("条件分支");
                        if (b.getGroups() == null || b.getGroups().isEmpty()) {
                            defaults++;
                        } else {
                            for (FlowConditionGroupDto g : b.getGroups()) {
                                validateGroupRecursive(g, b.getName());
                            }
                        }
                        if (b.getNodes() != null) validateStepList(b.getNodes(), false);
                    }
                    if (defaults > 1) throw new IllegalStateException("条件分支只能有一个“其他情况”默认分支");
                }
                case "PARALLEL" -> {
                    if (!topLevel) {
                        throw new IllegalStateException("分支内不支持再嵌套分支节点");
                    }
                    if (s.getBranches() == null || s.getBranches().size() < 2) {
                        throw new IllegalStateException("并行分支至少要有两个分支");
                    }
                    for (FlowBranchDto b : s.getBranches()) {
                        if (StrUtil.isBlank(b.getName())) b.setName("并行分支");
                        if (b.getGroups() != null && !b.getGroups().isEmpty()) {
                            throw new IllegalStateException("并行分支【" + b.getName() + "】不支持条件（全部分支同时执行）");
                        }
                        if (!hasTaskNode(b.getNodes())) {
                            throw new IllegalStateException("并行分支【" + b.getName() + "】至少要有一个审批人或办理人节点");
                        }
                        if (b.getNodes() != null) validateStepList(b.getNodes(), false);
                    }
                }
                case "INCLUSIVE" -> {
                    if (!topLevel) {
                        throw new IllegalStateException("分支内不支持再嵌套分支节点");
                    }
                    if (s.getBranches() == null || s.getBranches().isEmpty()) {
                        throw new IllegalStateException("包容分支至少要有一个分支");
                    }
                    for (FlowBranchDto b : s.getBranches()) {
                        if (StrUtil.isBlank(b.getName())) b.setName("包容分支");
                        if (b.getGroups() != null) {
                            for (FlowConditionGroupDto g : b.getGroups()) {
                                validateGroupRecursive(g, b.getName());
                            }
                        }
                        boolean always = b.getGroups() == null || b.getGroups().isEmpty();
                        if (!always && !hasTaskNode(b.getNodes())) {
                            throw new IllegalStateException("包容分支【" + b.getName() + "】至少要有一个审批人或办理人节点");
                        }
                        if (always && b.getNodes() != null && !b.getNodes().isEmpty() && !hasTaskNode(b.getNodes())) {
                            throw new IllegalStateException("包容分支【" + b.getName() + "】无条件分支如需抄送请至少添加一个审批/办理节点");
                        }
                        if (b.getNodes() != null) validateStepList(b.getNodes(), false);
                    }
                }
                case "ROUTE" -> {
                    if (!topLevel) {
                        throw new IllegalStateException("分支内不支持再嵌套分支节点");
                    }
                    if (s.getBranches() == null || s.getBranches().isEmpty()) {
                        throw new IllegalStateException("路由分支至少要有一个分支");
                    }
                    int defaults = 0;
                    for (FlowBranchDto b : s.getBranches()) {
                        if (StrUtil.isBlank(b.getName())) b.setName("路由分支");
                        if (b.getGroups() == null || b.getGroups().isEmpty()) {
                            defaults++;
                        } else {
                            for (FlowConditionGroupDto g : b.getGroups()) {
                                validateGroupRecursive(g, b.getName());
                            }
                        }
                        if (b.getNodes() != null && !b.getNodes().isEmpty()) {
                            throw new IllegalStateException("路由分支【" + b.getName() + "】没有节点列表（命中即跳转）");
                        }
                    }
                    if (defaults > 1) throw new IllegalStateException("路由分支只能有一个“其他情况”默认分支");
                }
                case "MESSAGE" -> {
                    if (topLevel && s.getMessage() == null) s.setMessage(new FlowMessageDto());
                    validateAutoNode(s);
                }
                case "EMAIL" -> {
                    if (s.getEmail() == null) s.setEmail(new FlowEmailDto());
                    validateAutoNode(s);
                }
                case "CARD" -> {
                    if (s.getCard() == null) s.setCard(new FlowCardDto());
                    validateAutoNode(s);
                }
                case "DATA" -> {
                    if (s.getData() == null) s.setData(new FlowDataDto());
                    validateAutoNode(s);
                }
                case "SCRIPT" -> {
                    if (s.getScript() == null) s.setScript(new FlowScriptDto());
                    validateAutoNode(s);
                }
                case "SUBFLOW" -> {
                    if (!topLevel) {
                        throw new IllegalStateException("分支内不支持子流程节点");
                    }
                    if (s.getSubflow() == null) s.setSubflow(new FlowSubflowDto());
                    validateAutoNode(s);
                }
                case "CONNECTOR" -> {
                    if (s.getConnector() == null) s.setConnector(new FlowConnectorDto());
                    validateAutoNode(s);
                }
                default -> throw new IllegalStateException("未知的步骤类型：" + s.getKind());
            }
        }
    }

    /** 服务层自动节点的配置校验（MESSAGE / EMAIL / CARD / DATA / SCRIPT / SUBFLOW / CONNECTOR）。 */
    private void validateAutoNode(FlowStepDto s) {
        if (StrUtil.isBlank(s.getName())) s.setName(s.getKind());
        switch (s.getKind()) {
            case "MESSAGE" -> {
                FlowMessageDto m = s.getMessage();
                if (m == null) throw new IllegalStateException("消息通知节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(m.getContent())) {
                    throw new IllegalStateException("消息通知节点【" + s.getName() + "】通知内容不能为空");
                }
                if (m.getRecipientsType() == null) m.setRecipientsType("USER");
                if ("USER".equals(m.getRecipientsType()) && (m.getUserIds() == null || m.getUserIds().isEmpty())) {
                    throw new IllegalStateException("消息通知节点【" + s.getName() + "】指定成员时至少选择一人");
                }
                if ("ROLE".equals(m.getRecipientsType()) && StrUtil.isBlank(m.getRole())) {
                    throw new IllegalStateException("消息通知节点【" + s.getName() + "】指定角色时未选择角色");
                }
            }
            case "EMAIL" -> {
                FlowEmailDto m = s.getEmail();
                if (m == null) throw new IllegalStateException("发送邮件节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(m.getSubject()) && StrUtil.isBlank(m.getContent())) {
                    throw new IllegalStateException("发送邮件节点【" + s.getName() + "】主题与内容不能都为空");
                }
                if (m.getRecipientsType() == null) m.setRecipientsType("USER");
                if ("USER".equals(m.getRecipientsType()) && (m.getUserIds() == null || m.getUserIds().isEmpty())) {
                    throw new IllegalStateException("发送邮件节点【" + s.getName() + "】指定成员时至少选择一人");
                }
                if ("ROLE".equals(m.getRecipientsType()) && StrUtil.isBlank(m.getRole())) {
                    throw new IllegalStateException("发送邮件节点【" + s.getName() + "】指定角色时未选择角色");
                }
            }
            case "CARD" -> {
                FlowCardDto c = s.getCard();
                if (c == null) throw new IllegalStateException("卡片节点【" + s.getName() + "】配置缺失");
                if (c.getAction() == null) c.setAction("SEND");
                if ("SEND".equals(c.getAction()) && StrUtil.isBlank(c.getTitle()) && StrUtil.isBlank(c.getContent())) {
                    throw new IllegalStateException("卡片节点【" + s.getName() + "】标题与内容不能都为空");
                }
                if ("UPDATE".equals(c.getAction()) && c.getCardId() == null) {
                    throw new IllegalStateException("卡片节点【" + s.getName() + "】更新卡片时须指定卡片 id");
                }
            }
            case "DATA" -> {
                FlowDataDto d = s.getData();
                if (d == null) throw new IllegalStateException("数据节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(d.getOperation())) {
                    throw new IllegalStateException("数据节点【" + s.getName() + "】未选择操作（新增/更新/获取单条/获取多条/删除）");
                }
                if (!List.of("CREATE", "UPDATE", "GET_ONE", "GET_MANY", "DELETE").contains(d.getOperation())) {
                    throw new IllegalStateException("数据节点【" + s.getName() + "】操作无效：" + d.getOperation());
                }
                if (("UPDATE".equals(d.getOperation()) || "DELETE".equals(d.getOperation())
                        || "GET_ONE".equals(d.getOperation()))
                        && d.getRecordId() == null && StrUtil.isBlank(d.getTargetField())) {
                    throw new IllegalStateException("数据节点【" + s.getName() + "】更新/删除/获取单条时须指定记录 id 或目标变量");
                }
                if ("CREATE".equals(d.getOperation()) && (d.getFields() == null || d.getFields().isEmpty())) {
                    throw new IllegalStateException("数据节点【" + s.getName() + "】新增数据时至少填写一个字段");
                }
            }
            case "SCRIPT" -> {
                FlowScriptDto sc = s.getScript();
                if (sc == null) throw new IllegalStateException("脚本节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(sc.getScript())) {
                    throw new IllegalStateException("脚本节点【" + s.getName() + "】脚本内容不能为空");
                }
                String err = FlowScriptEvaluator.validate(sc.getScript());
                if (err != null) {
                    throw new IllegalStateException("脚本节点【" + s.getName() + "】脚本错误：" + err);
                }
            }
            case "SUBFLOW" -> {
                FlowSubflowDto sf = s.getSubflow();
                if (sf == null) throw new IllegalStateException("子流程节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(sf.getTargetFlowCode())) {
                    throw new IllegalStateException("子流程节点【" + s.getName() + "】未选择目标流程");
                }
                if (!allFlowCodes().contains(sf.getTargetFlowCode())) {
                    throw new IllegalStateException("子流程节点【" + s.getName() + "】目标流程无效："
                            + sf.getTargetFlowCode());
                }
            }
            case "CONNECTOR" -> {
                FlowConnectorDto c = s.getConnector();
                if (c == null) throw new IllegalStateException("连接器节点【" + s.getName() + "】配置缺失");
                if (StrUtil.isBlank(c.getService())) {
                    throw new IllegalStateException("连接器节点【" + s.getName() + "】未填写连接器服务名");
                }
            }
            default -> {
            }
        }
    }

    /** 递归校验一个条件组（含嵌套子组）：组内至少要有一个条件或子组；条件逐个校验。 */
    private void validateGroupRecursive(FlowConditionGroupDto g, String branchName) {
        if (g == null) throw new IllegalStateException("条件分支【" + branchName + "】的条件组不能为空");
        boolean hasCond = g.getConditions() != null && !g.getConditions().isEmpty();
        boolean hasSub = g.getGroups() != null && !g.getGroups().isEmpty();
        if (!hasCond && !hasSub) {
            throw new IllegalStateException("条件分支【" + branchName + "】的条件组不能为空");
        }
        if (hasCond) {
            for (FlowConditionDto c : g.getConditions()) validateCondition(c, branchName);
        }
        if (hasSub) {
            for (FlowConditionGroupDto sub : g.getGroups()) validateGroupRecursive(sub, branchName);
        }
    }

    /** 审批人 / 办理人节点校验（isApprover 为 false 时跳过审批方式校验）。 */
    private void validateTaskNode(FlowStepDto s, boolean isApprover) {
        if (StrUtil.isBlank(s.getName())) s.setName(isApprover ? "审批人" : "办理人");
        if (StrUtil.isBlank(s.getRuleType())) {
            throw new IllegalStateException("节点【" + s.getName() + "】未设置审批人/办理人规则");
        }
        switch (s.getRuleType()) {
            case "SPECIFIC_USER" -> {
                if (s.getUserIds() == null || s.getUserIds().size() != 1) {
                    throw new IllegalStateException("节点【" + s.getName() + "】指定成员须恰好选择一人");
                }
                requireUserExists(s.getUserIds().get(0), s.getName());
            }
            case "ROLE" -> {
                if (StrUtil.isBlank(s.getRole())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】未选择角色");
                }
                try {
                    Role.valueOf(s.getRole());
                } catch (IllegalArgumentException e) {
                    throw new IllegalStateException("节点【" + s.getName() + "】角色无效：" + s.getRole());
                }
            }
            case "ANY_ONE", "ALL" -> {
                if (s.getUserIds() == null || s.getUserIds().isEmpty()) {
                    throw new IllegalStateException("节点【" + s.getName() + "】至少选择一人");
                }
                for (Long id : s.getUserIds()) requireUserExists(id, s.getName());
            }
            case "MULTI_LEVEL_MANAGER" -> {
                if (s.getDeptLevel() == null || s.getDeptLevel() < 1 || s.getDeptLevel() > 20) {
                    throw new IllegalStateException("节点【" + s.getName() + "】多级主管的级数须在 1~20 之间");
                }
            }
            case "DEPT_MANAGER", "DIRECT_MANAGER", "DEPT_CONTACT", "SUPERIOR", "SELF", "SELF_SELECT" -> {
                // 无需额外参数（部门负责人按申请人部门解析；直属主管无人时自动跳过；接口人回退为部门负责人；发起人本人即申请人）
            }
            case "FORM_FIELD" -> {
                if (StrUtil.isBlank(s.getFormField())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】表单内成员字段未填写字段名");
                }
            }
            case "FROM_VARIABLE" -> {
                if (StrUtil.isBlank(s.getVariableName())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】从流程变量获取时未填写变量名");
                }
            }
            case "THIRD_PARTY" -> {
                // 第三方服务未接入：保存配置后运行时跳过并记日志（见 README）
            }
            default -> throw new IllegalStateException("节点【" + s.getName() + "】规则无效：" + s.getRuleType());
        }
        if (s.getMultiMode() == null) s.setMultiMode("ANY");
        switch (s.getMultiMode()) {
            case "ANY", "ALL" -> {
            }
            case "RATIO" -> {
                if (s.getRatioValue() == null || s.getRatioValue() < 1 || s.getRatioValue() > 100) {
                    throw new IllegalStateException("节点【" + s.getName() + "】按比例通过的比例须在 1~100 之间");
                }
            }
            case "COUNT" -> {
                if (s.getCountValue() == null || s.getCountValue() < 1) {
                    throw new IllegalStateException("节点【" + s.getName() + "】指定人数通过的人数须 ≥ 1");
                }
            }
            case "SEQUENTIAL" -> {
                if (!"HANDLER".equals(s.getKind())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】依次审批仅办理人节点可用");
                }
                if (s.getUserIds() == null || s.getUserIds().isEmpty()) {
                    throw new IllegalStateException("节点【" + s.getName() + "】依次审批至少选择一人");
                }
                for (Long id : s.getUserIds()) requireUserExists(id, s.getName());
            }
            default -> throw new IllegalStateException("节点【" + s.getName() + "】多人审批方式无效：" + s.getMultiMode());
        }
        if (isApprover) {
            if (s.getApprovalType() == null) s.setApprovalType("MANUAL");
            if (!List.of("MANUAL", "AUTO_PASS", "AUTO_REJECT").contains(s.getApprovalType())) {
                throw new IllegalStateException("节点【" + s.getName() + "】审批方式无效：" + s.getApprovalType());
            }
        }
        if (s.getEmptyHandler() == null) s.setEmptyHandler("SKIP");
        if (!"SKIP".equals(s.getEmptyHandler()) && !"TO_ADMIN".equals(s.getEmptyHandler())) {
            throw new IllegalStateException("节点【" + s.getName() + "】审批人为空处理无效：" + s.getEmptyHandler());
        }
        // 条件模式：条件审批人列表校验（SELF_SELECT 不允许出现在条件审批人里）
        if (s.getConditionMode() == null) s.setConditionMode("FIXED");
        if (!List.of("FIXED", "CONDITION", "MULTI_CONDITION").contains(s.getConditionMode())) {
            throw new IllegalStateException("节点【" + s.getName() + "】条件模式无效：" + s.getConditionMode());
        }
        if (!"FIXED".equals(s.getConditionMode())) {
            if (s.getConditionApprovers() == null || s.getConditionApprovers().isEmpty()) {
                throw new IllegalStateException("节点【" + s.getName() + "】条件模式至少要配置一个条件审批人");
            }
            for (FlowConditionApproverDto ca : s.getConditionApprovers()) {
                if (ca.getGroups() == null || ca.getGroups().isEmpty()) {
                    throw new IllegalStateException("节点【" + s.getName() + "】条件审批人的条件组不能为空");
                }
                for (FlowConditionGroupDto g : ca.getGroups()) validateGroupRecursive(g, s.getName());
                if (ca.getStep() == null || StrUtil.isBlank(ca.getStep().getRuleType())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】条件审批人未设置审批人规则");
                }
                if ("SELF_SELECT".equals(ca.getStep().getRuleType())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】条件审批人不支持发起人自选");
                }
                // 条件审批人只校验规则本身（不校验其条件模式，避免嵌套）
                FlowStepDto condStep = ca.getStep();
                String savedMode = condStep.getConditionMode();
                condStep.setConditionMode("FIXED");
                validateTaskNodeShallow(condStep, isApprover);
                condStep.setConditionMode(savedMode);
            }
        }
        // 字段权限 / 按钮 / 驳回 / 高级设置：只做取值校验
        if (s.getFieldPermissions() != null) {
            for (FlowFieldPermissionDto fp : s.getFieldPermissions()) {
                if (StrUtil.isBlank(fp.getField()) || StrUtil.isBlank(fp.getPermission())
                        || !List.of("EDIT", "VIEW", "HIDDEN").contains(fp.getPermission())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】字段权限配置无效");
                }
            }
        }
        if (s.getButtons() != null && s.getButtons().getAddSignCap() != null && s.getButtons().getAddSignCap() < 0) {
            throw new IllegalStateException("节点【" + s.getName() + "】加签人数上限不能为负数");
        }
        if (s.getAdvanced() != null && s.getAdvanced().getTimeout() != null) {
            FlowTimeoutDto t = s.getAdvanced().getTimeout();
            if (t.isEnabled()) {
                if (t.getDuration() <= 0) {
                    throw new IllegalStateException("节点【" + s.getName() + "】超时时长须大于 0");
                }
                if (StrUtil.isBlank(t.getUnit()) || !List.of("WORKDAY", "NATURAL_DAY", "HOUR", "MINUTE").contains(t.getUnit())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】超时时间单位无效");
                }
                if (StrUtil.isBlank(t.getAction()) || !List.of("REMIND", "AUTO_PASS", "AUTO_REJECT", "AUTO_TRANSFER", "JUMP").contains(t.getAction())) {
                    throw new IllegalStateException("节点【" + s.getName() + "】超时动作无效");
                }
                if ("REMIND".equals(t.getAction()) && t.getRemindCount() != null
                        && (t.getRemindCount() < 1 || t.getRemindCount() > 10)) {
                    throw new IllegalStateException("节点【" + s.getName() + "】超时提醒次数须在 1~10 之间");
                }
            }
        }
    }

    /** 条件审批人内部节点的浅校验（只校验规则与多人方式，不递归条件模式）。 */
    private void validateTaskNodeShallow(FlowStepDto s, boolean isApprover) {
        switch (s.getRuleType()) {
            case "SPECIFIC_USER" -> {
                if (s.getUserIds() == null || s.getUserIds().size() != 1) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】指定成员须恰好选择一人");
                }
                requireUserExists(s.getUserIds().get(0), s.getName());
            }
            case "ROLE" -> {
                if (StrUtil.isBlank(s.getRole())) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】未选择角色");
                }
                Role.valueOf(s.getRole());
            }
            case "ANY_ONE", "ALL" -> {
                if (s.getUserIds() == null || s.getUserIds().isEmpty()) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】至少选择一人");
                }
                for (Long id : s.getUserIds()) requireUserExists(id, s.getName());
            }
            case "MULTI_LEVEL_MANAGER" -> {
                if (s.getDeptLevel() == null || s.getDeptLevel() < 1 || s.getDeptLevel() > 20) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】多级主管的级数须在 1~20 之间");
                }
            }
            case "DEPT_MANAGER", "DIRECT_MANAGER", "DEPT_CONTACT", "SUPERIOR", "SELF" -> {
            }
            case "FORM_FIELD" -> {
                if (StrUtil.isBlank(s.getFormField())) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】未填写表单内成员字段名");
                }
            }
            case "FROM_VARIABLE" -> {
                if (StrUtil.isBlank(s.getVariableName())) {
                    throw new IllegalStateException("条件审批人【" + s.getName() + "】未填写变量名");
                }
            }
            case "THIRD_PARTY" -> {
            }
            default -> throw new IllegalStateException("条件审批人【" + s.getName() + "】规则无效：" + s.getRuleType());
        }
        if (s.getMultiMode() == null) s.setMultiMode("ANY");
        if (!List.of("ANY", "ALL", "RATIO", "COUNT").contains(s.getMultiMode())) {
            throw new IllegalStateException("条件审批人【" + s.getName() + "】多人审批方式无效");
        }
    }

    private void validateCondition(FlowConditionDto c, String branchName) {
        if (c == null || StrUtil.isBlank(c.getField()) || StrUtil.isBlank(c.getOp())) {
            throw new IllegalStateException("条件分支【" + branchName + "】的条件不完整（字段/运算符缺一不可）");
        }
        boolean noValueOp = "hasValue".equals(c.getOp()) || "noValue".equals(c.getOp());
        if (!noValueOp && StrUtil.isBlank(c.getValue())
                && (c.getValues() == null || c.getValues().isEmpty())) {
            throw new IllegalStateException("条件分支【" + branchName + "】的条件值不能为空");
        }
        if ("days".equals(c.getField()) || "hours".equals(c.getField())) {
            if (!List.of("gt", "ge", "lt", "le", "eq", "ne", "hasValue", "noValue", "in", "notIn").contains(c.getOp())) {
                throw new IllegalStateException("条件分支【" + branchName + "】不支持的运算符：" + c.getOp());
            }
            if (List.of("gt", "ge", "lt", "le", "eq", "ne").contains(c.getOp())) {
                try {
                    Double.parseDouble(c.getValue());
                } catch (NumberFormatException e) {
                    throw new IllegalStateException("条件分支【" + branchName + "】的条件值必须是数字：" + c.getValue());
                }
            }
        } else if ("subType".equals(c.getField()) || "dept".equals(c.getField())) {
            if (!List.of("eq", "ne", "contains", "notContains", "hasValue", "noValue", "in", "notIn").contains(c.getOp())) {
                throw new IllegalStateException("条件分支【" + branchName + "】字段 " + c.getField()
                        + " 只支持等于/不等于/包含/不包含/有值/没有值/等于任意一个/不等于任意一个");
            }
        } else {
            throw new IllegalStateException("条件分支【" + branchName + "】不支持的字段：" + c.getField()
                    + "（仅支持 days / hours / subType / dept）");
        }
    }

    private void requireUserExists(Long userId, String nodeName) {
        if (userId == null || userMapper.selectById(userId) == null) {
            throw new IllegalStateException("节点【" + nodeName + "】选择的用户不存在：id=" + userId);
        }
    }

    /** 审批/办理节点数（条件/并行/包容/路由分支内的也算）。 */
    private int countApprovers(List<FlowStepDto> steps) {
        if (steps == null) return 0;
        int n = 0;
        for (FlowStepDto s : steps) {
            if ("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind())) n++;
            else if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) n += countApprovers(b.getNodes());
            }
        }
        return n;
    }

    /** 步骤列表里是否至少有一个审批/办理节点。 */
    private boolean hasTaskNode(List<FlowStepDto> steps) {
        if (steps == null) return false;
        for (FlowStepDto s : steps) {
            if ("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind())) return true;
        }
        return false;
    }

    private DefJson buildDefJson(FlowDefinitionDto dto, Definition existing) {
        CodeAssigner assigner = new CodeAssigner();
        assigner.assign(dto.getSteps(), "start");
        List<CcEntry> ccList = assigner.ccList;
        // 步骤 id → 步骤对象（路由分支按 id 找目标步骤）
        Map<String, FlowStepDto> stepsById = new HashMap<>();
        indexStepsById(dto.getSteps(), stepsById);
        // 归一化：驳回回退节点 / 超时跳转节点在前端可能是新建步骤的 id（无 nodeCode），
        // 保存时按 id 找到目标步骤并换成其分配的 nodeCode（与路由分支目标的解析方式一致）
        normalizeNodeCodeRefs(dto.getSteps(), stepsById, assigner);

        DefJson def = new DefJson();
        def.setFlowCode(dto.getFlowCode());
        def.setFlowName(dto.getFlowName());
        if (!ccList.isEmpty()) {
            def.setExt(Jsons.write(Map.of("cc", ccList)));
        }
        List<NodeJson> nodes = new ArrayList<>();
        // 开始节点：ext 里存发起节点配置与自动审批规则（解析时读回）
        NodeJson start = new NodeJson().setNodeType(0).setNodeCode("start").setNodeName("提交申请")
                .setCoordinate("100,80");
        List<Map<String, String>> startExt = new ArrayList<>();
        if (dto.getInitiatorConfig() != null) {
            startExt.add(Map.of("code", "initiatorConfig", "value", Jsons.write(dto.getInitiatorConfig())));
        }
        if (dto.getAutoApproval() != null) {
            startExt.add(Map.of("code", "autoApproval", "value", Jsons.write(dto.getAutoApproval())));
        }
        if (StrUtil.isNotBlank(dto.getOvertimeConvertMode())) {
            startExt.add(Map.of("code", "overtimeConvertMode", "value", Jsons.write(dto.getOvertimeConvertMode())));
        }
        if (!startExt.isEmpty()) start.setExt(Jsons.write(startExt));
        nodes.add(start);
        BuildCtx ctx = new BuildCtx(assigner, stepsById);
        ChainBuild chain = buildSequence(dto.getSteps(), "end", ctx, 1);
        start.setSkipList(List.of(new SkipJson().setNowNodeCode("start").setNextNodeCode(chain.entry)
                .setSkipName("提交").setSkipType("PASS")));
        nodes.addAll(chain.nodes);
        // 结束节点
        nodes.add(new NodeJson().setNodeType(2).setNodeCode("end").setNodeName("结束")
                .setCoordinate("100," + (80 + (chain.nodes.size() + 1) * 120))
                .setSkipList(List.of()));
        def.setNodeList(nodes);
        return def;
    }

    /**
     * 构建上下文：派生条件变量注册表（WarmFlow 没有的运算符 hasValue/noValue/in/notIn
     * 在发起时由 Java 算出，边条件写成 eq@@派生变量|true；原始条件存在网关节点 ext 的
     * derivedConds 里，解析时读回前端展示）。
     */
    private static class BuildCtx {
        final CodeAssigner assigner;
        final Map<String, FlowStepDto> stepsById;
        /** 网关编码 →（派生变量名 → 条件 {field, op, value, values?}） */
        final Map<String, Map<String, Map<String, Object>>> derivedConds = new LinkedHashMap<>();
        int derivedSeq = 0;

        BuildCtx(CodeAssigner assigner, Map<String, FlowStepDto> stepsById) {
            this.assigner = assigner;
            this.stepsById = stepsById;
        }

        /** 一个条件的 WarmFlow 边表达式；非原生运算符注册派生变量。 */
        String exprFor(FlowConditionDto c, String gwCode) {
            if (List.of("hasValue", "noValue", "in", "notIn").contains(c.getOp())) {
                String var = "dc_" + gwCode + "_" + (++derivedSeq);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("field", c.getField());
                m.put("op", c.getOp());
                m.put("value", c.getValue() == null ? "" : c.getValue());
                if (c.getValues() != null) m.put("values", c.getValues());
                derivedConds.computeIfAbsent(gwCode, k -> new LinkedHashMap<>()).put(var, m);
                return "eq@@" + var + "|true";
            }
            return c.getOp() + "@@" + c.getField() + "|" + c.getValue();
        }

        /** 某网关的派生条件 ext（无派生条件时返回 null）。 */
        String derivedExtOf(String gwCode) {
            Map<String, Map<String, Object>> m = derivedConds.get(gwCode);
            if (m == null || m.isEmpty()) return null;
            return Jsons.write(List.of(Map.of("code", "derivedConds", "value", Jsons.write(m))));
        }
    }

    private void indexStepsById(List<FlowStepDto> steps, Map<String, FlowStepDto> out) {
        if (steps == null) return;
        for (FlowStepDto s : steps) {
            if (s.getId() != null) out.put(s.getId(), s);
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) indexStepsById(b.getNodes(), out);
            }
        }
    }

    /** 正向遍历：给任务节点/网关分配编码，并收集抄送配置（含触发位置）。 */
    private static class CodeAssigner {
        private int nodeSeq = 0;
        private int gwSeq = 0;
        /** 审批/办理/自动步骤 → 节点编码（展开链时为链首节点编码） */
        final Map<FlowStepDto, String> nodeCodes = new IdentityHashMap<>();
        /** 展开链步骤 → 该链全部节点编码（多级主管 / 依次办理；普通节点只有一个编码） */
        final Map<FlowStepDto, List<String>> chainCodes = new IdentityHashMap<>();
        /** 分支步骤 → 分流网关编码 */
        final Map<FlowStepDto, String> gatewayCodes = new IdentityHashMap<>();
        /** 并行/包容步骤 → 汇合网关编码 */
        final Map<FlowStepDto, String> joinGatewayCodes = new IdentityHashMap<>();
        /** 条件组 → 该组 AND 链的嵌套网关编码（按条件顺序，第 i 个嵌套网关承载第 i+1 个条件） */
        final Map<FlowConditionGroupDto, List<String>> groupGatewayCodes = new IdentityHashMap<>();
        final List<CcEntry> ccList = new ArrayList<>();

        /** 遍历步骤列表；scopeStart 为当前作用域内首个抄送的触发位置（start 或分支网关编码）。 */
        void assign(List<FlowStepDto> steps, String scopeStart) {
            String prev = scopeStart;
            if (steps == null) return;
            for (FlowStepDto s : steps) {
                if ("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind())
                        || isAutoKind(s.getKind())) {
                    List<String> codes = new ArrayList<>();
                    if ("MULTI_LEVEL_MANAGER".equals(s.getRuleType())) {
                        int levels = s.getDeptLevel() == null ? 2 : s.getDeptLevel();
                        for (int i = 0; i < levels; i++) codes.add("node" + (++nodeSeq));
                    } else if ("HANDLER".equals(s.getKind()) && "SEQUENTIAL".equals(s.getMultiMode())
                            && s.getUserIds() != null && !s.getUserIds().isEmpty()) {
                        for (int i = 0; i < s.getUserIds().size(); i++) codes.add("node" + (++nodeSeq));
                    } else {
                        codes.add("node" + (++nodeSeq));
                    }
                    chainCodes.put(s, codes);
                    nodeCodes.put(s, codes.get(0));
                    prev = codes.get(codes.size() - 1);
                } else if ("CC".equals(s.getKind())) {
                    CcEntry cc = new CcEntry();
                    cc.name = s.getName();
                    cc.userIds = s.getUserIds() == null ? List.of() : s.getUserIds();
                    cc.after = prev;
                    ccList.add(cc);
                } else if ("CONDITION".equals(s.getKind()) || "ROUTE".equals(s.getKind())) {
                    String gwCode = "gw" + (++gwSeq);
                    gatewayCodes.put(s, gwCode);
                    if (s.getBranches() != null) {
                        for (FlowBranchDto b : s.getBranches()) {
                            assignGroupGateways(b);
                            // 分支内步骤：作用域起点为该分支的网关（分支内首个抄送在分支进入时触发）
                            assign(b.getNodes(), gwCode);
                        }
                    }
                } else if ("PARALLEL".equals(s.getKind()) || "INCLUSIVE".equals(s.getKind())) {
                    String gwCode = "gw" + (++gwSeq);
                    gatewayCodes.put(s, gwCode);
                    String joinCode = "gw" + (++gwSeq);
                    joinGatewayCodes.put(s, joinCode);
                    if (s.getBranches() != null) {
                        for (FlowBranchDto b : s.getBranches()) {
                            // 包容分支的多条件组用派生变量，不需要嵌套网关
                            assign(b.getNodes(), gwCode);
                        }
                    }
                }
            }
        }

        /** 给一个分支的各条件组分配 AND 嵌套网关编码（仅条件/路由分支用；嵌套子组已展平）。 */
        private void assignGroupGateways(FlowBranchDto b) {
            if (b.getGroups() == null) return;
            for (FlowConditionGroupDto g : b.getGroups()) {
                List<String> nested = new ArrayList<>();
                int k = flattenSize(g);
                for (int i = 1; i < k; i++) nested.add("gw" + (++gwSeq));
                groupGatewayCodes.put(g, nested);
            }
        }

        private int flattenSize(FlowConditionGroupDto g) {
            if (g == null) return 0;
            int n = g.getConditions() == null ? 0 : g.getConditions().size();
            if (g.getGroups() != null) {
                for (FlowConditionGroupDto sub : g.getGroups()) n += flattenSize(sub);
            }
            return n;
        }
    }

    /** 服务层自动节点 kind（MESSAGE / EMAIL / CARD / DATA / SCRIPT / SUBFLOW / CONNECTOR）。 */
    public static boolean isAutoKind(String kind) {
        return "MESSAGE".equals(kind) || "EMAIL".equals(kind) || "CARD".equals(kind)
                || "DATA".equals(kind) || "SCRIPT".equals(kind) || "SUBFLOW".equals(kind)
                || "CONNECTOR".equals(kind);
    }

    private static class ChainBuild {
        String entry;
        List<NodeJson> nodes = new ArrayList<>();
    }

    /**
     * 反向构建一条步骤链：target 为链的汇合目标（下一节点编码或 end）。
     * 节点按正向执行顺序排在 result.nodes 里；entry 为链的入口节点编码（链为空时为 rejoin）。
     */
    /**
     * 反向构建一条步骤链：target 为链的汇合目标（下一节点编码或 end）。
     * 节点按正向执行顺序排在 result.nodes 里；entry 为链的入口节点编码（链为空时为 rejoin）。
     */
    private ChainBuild buildSequence(List<FlowStepDto> steps, String rejoin, BuildCtx ctx, int depth) {
        ChainBuild result = new ChainBuild();
        String target = rejoin;
        if (steps != null) {
            for (int i = steps.size() - 1; i >= 0; i--) {
                FlowStepDto s = steps.get(i);
                if ("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind()) || isAutoKind(s.getKind())) {
                    target = buildTaskChain(s, target, ctx, depth, result);
                } else if ("CC".equals(s.getKind())) {
                    // 抄送节点不产生 WarmFlow 节点（只存在 ext 配置里）
                } else if ("CONDITION".equals(s.getKind())) {
                    target = buildConditionGateway(s, target, ctx, depth, result);
                } else if ("ROUTE".equals(s.getKind())) {
                    target = buildRouteGateway(s, target, ctx, depth, result);
                } else if ("PARALLEL".equals(s.getKind()) || "INCLUSIVE".equals(s.getKind())) {
                    target = buildParallelGateways(s, target, ctx, depth, result);
                }
            }
        }
        result.entry = target;
        return result;
    }

    /**
     * 一个审批/办理/自动步骤 → 一串任务节点。
     * 多级主管按级数展开为链（第 1 级部门负责人，其后各级为 HR）；
     * 依次办理按 userIds 顺序展开为链；其余步骤为单个节点。
     * 链上节点共享 groupKey（ext），解析时合并回一个步骤。
     */
    private String buildTaskChain(FlowStepDto s, String target, BuildCtx ctx, int depth, ChainBuild result) {
        List<String> codes = ctx.assigner.chainCodes.get(s);
        if (codes == null || codes.isEmpty()) codes = List.of("nodeX" + Math.abs(s.hashCode()));
        String next = target;
        for (int k = codes.size() - 1; k >= 0; k--) {
            String code = codes.get(k);
            NodeJson node = new NodeJson().setNodeType(1).setNodeCode(code)
                    .setNodeName(chainNodeName(s, k, codes.size()))
                    .setPermissionFlag(chainPermissionFlag(s, k, code))
                    .setNodeRatio(chainNodeRatio(s, k, codes.size()))
                    .setCoordinate((100 + depth * 60) + "," + (80 + result.nodes.size() * 120));
            String ext = nodeExtOf(s, k, codes.size());
            if (ext != null) node.setExt(ext);
            node.setSkipList(List.of(new SkipJson().setNowNodeCode(code).setNextNodeCode(next)
                    .setSkipName("HANDLER".equals(s.getKind()) ? "办理"
                            : (isAutoKind(s.getKind()) ? "执行" : "通过")).setSkipType("PASS")));
            result.nodes.add(0, node);
            next = code;
        }
        return codes.get(0);
    }

    private String chainNodeName(FlowStepDto s, int k, int size) {
        if (size <= 1) return s.getName();
        if ("MULTI_LEVEL_MANAGER".equals(s.getRuleType())) return s.getName() + "（第" + (k + 1) + "级）";
        return s.getName() + "（第" + (k + 1) + "人）";
    }

    private String chainPermissionFlag(FlowStepDto s, int k, String code) {
        // 自动节点没有审批人规则：占位变量，任务到达时由 autoAdvance 自动执行并通过
        if (isAutoKind(s.getKind())) {
            return "${systemNode}";
        }
        if ("MULTI_LEVEL_MANAGER".equals(s.getRuleType())) {
            return k == 0 ? "${deptManager}" : "${hrUser}";
        }
        if ("HANDLER".equals(s.getKind()) && "SEQUENTIAL".equals(s.getMultiMode())
                && s.getUserIds() != null && k < s.getUserIds().size()) {
            return "user:" + s.getUserIds().get(k);
        }
        return permissionFlagOf(s, code);
    }

    /** 链上节点的 nodeRatio：链内单人节点一律或签；单节点按步骤的多人方式。 */
    private String chainNodeRatio(FlowStepDto s, int k, int size) {
        if (size > 1) return "0";
        return nodeRatioOf(s);
    }

    /** 步骤的多人审批方式 → WarmFlow nodeRatio（0 或签 / 100 会签 / 数字 票签比例 / passCount=N 指定人数）。 */
    private String nodeRatioOf(FlowStepDto s) {
        return switch (s.getMultiMode() == null ? "ANY" : s.getMultiMode()) {
            case "ALL" -> "100";
            case "RATIO" -> String.valueOf(s.getRatioValue() == null ? 50 : s.getRatioValue());
            case "COUNT" -> "passCount=" + (s.getCountValue() == null ? 1 : s.getCountValue());
            case "SEQUENTIAL" -> "sequence";
            default -> "0";
        };
    }

    /** 条件分支：互斥网关 + 分支链路（见类注释）。 */
    private String buildConditionGateway(FlowStepDto s, String target, BuildCtx ctx, int depth, ChainBuild result) {
        String gwCode = ctx.assigner.gatewayCodes.get(s);
        List<SkipJson> edges = new ArrayList<>();
        List<NodeJson> block = new ArrayList<>();
        List<NodeJson> nestedGateways = new ArrayList<>();
        SkipJson defaultEdge = null;
        boolean hasDefault = false;
        if (s.getBranches() != null) {
            for (FlowBranchDto b : s.getBranches()) {
                ChainBuild branchChain = buildSequence(b.getNodes(), target, ctx, depth + 1);
                String branchEntry = branchChain.entry;
                if (b.getGroups() == null || b.getGroups().isEmpty()) {
                    defaultEdge = new SkipJson().setNowNodeCode(gwCode).setNextNodeCode(branchEntry)
                            .setSkipName(b.getName()).setSkipType("PASS");
                    hasDefault = true;
                } else {
                    for (FlowConditionGroupDto g : b.getGroups()) {
                        buildGroupEdges(gwCode, g, branchEntry, target, ctx, edges, nestedGateways,
                                b.getName(), depth);
                    }
                }
                block.addAll(branchChain.nodes);
            }
        }
        if (!hasDefault) {
            defaultEdge = new SkipJson().setNowNodeCode(gwCode).setNextNodeCode(target)
                    .setSkipName("其他情况").setSkipType("PASS");
        }
        edges.add(defaultEdge);
        NodeJson gw = new NodeJson().setNodeType(3).setNodeCode(gwCode).setNodeName("条件分支")
                .setCoordinate((100 + depth * 60) + "," + (80 + result.nodes.size() * 120));
        String derivedExt = ctx.derivedExtOf(gwCode);
        if (derivedExt != null) gw.setExt(derivedExt);
        gw.setSkipList(edges);
        block.add(0, gw);
        block.addAll(nestedGateways);
        result.nodes.addAll(0, block);
        return gwCode;
    }

    /**
     * 路由分支：互斥网关，命中分支的边直接指向目标节点编码（定义层跳转）。
     * 未命中走默认边继续正常流程。分支没有节点列表。
     */
    private String buildRouteGateway(FlowStepDto s, String target, BuildCtx ctx, int depth, ChainBuild result) {
        String gwCode = ctx.assigner.gatewayCodes.get(s);
        List<SkipJson> edges = new ArrayList<>();
        List<NodeJson> nestedGateways = new ArrayList<>();
        SkipJson defaultEdge = null;
        boolean hasDefault = false;
        if (s.getBranches() != null) {
            for (FlowBranchDto b : s.getBranches()) {
                if (b.getGroups() == null || b.getGroups().isEmpty()) {
                    // 默认分支：不跳转，继续正常流程
                    defaultEdge = new SkipJson().setNowNodeCode(gwCode).setNextNodeCode(target)
                            .setSkipName(b.getName()).setSkipType("PASS");
                    hasDefault = true;
                } else {
                    FlowStepDto targetStep = ctx.stepsById.get(b.getTargetStepId());
                    if (targetStep == null) {
                        throw new IllegalStateException("路由分支【" + b.getName() + "】的目标节点不存在");
                    }
                    String targetCode = ctx.assigner.nodeCodes.get(targetStep);
                    if (targetCode == null) {
                        throw new IllegalStateException("路由分支【" + b.getName() + "】的目标节点不是审批/办理节点");
                    }
                    for (FlowConditionGroupDto g : b.getGroups()) {
                        buildGroupEdges(gwCode, g, targetCode, target, ctx, edges, nestedGateways,
                                b.getName(), depth);
                    }
                }
            }
        }
        if (!hasDefault) {
            defaultEdge = new SkipJson().setNowNodeCode(gwCode).setNextNodeCode(target)
                    .setSkipName("其他情况").setSkipType("PASS");
        }
        edges.add(defaultEdge);
        NodeJson gw = new NodeJson().setNodeType(3).setNodeCode(gwCode).setNodeName("路由分支")
                .setCoordinate((100 + depth * 60) + "," + (80 + result.nodes.size() * 120));
        String derivedExt = ctx.derivedExtOf(gwCode);
        if (derivedExt != null) gw.setExt(derivedExt);
        gw.setSkipList(edges);
        List<NodeJson> block = new ArrayList<>();
        block.add(gw);
        block.addAll(nestedGateways);
        result.nodes.addAll(0, block);
        return gwCode;
    }

    /**
     * 一个条件组的边（含 AND 嵌套网关链）：G --c1--> N1 --c2--> … --ck--> branchEntry；
     * 每个嵌套网关的条件边挂在它自己的 skipList 里，另有一条默认边到汇合点 target。
     * edges 里只放从 gwCode 出发的边（每组第一条）；nestedGateways 收集嵌套网关节点。
     * 嵌套子组先展平为 AND 条件列表（AND 可结合，语义不变）。
     */
    private void buildGroupEdges(String gwCode, FlowConditionGroupDto g, String branchEntry, String target,
                                 BuildCtx ctx, List<SkipJson> edges, List<NodeJson> nestedGateways,
                                 String branchName, int depth) {
        List<FlowConditionDto> conds = flattenConditions(g);
        List<String> nested = ctx.assigner.groupGatewayCodes.getOrDefault(g, List.of());
        String from = gwCode;
        for (int ci = 0; ci < conds.size(); ci++) {
            String to = (ci == conds.size() - 1) ? branchEntry : nested.get(ci);
            SkipJson edge = new SkipJson().setNowNodeCode(from).setNextNodeCode(to)
                    .setSkipName(ci == 0 ? branchName : null).setSkipType("PASS")
                    .setSkipCondition(ctx.exprFor(conds.get(ci), gwCode));
            if (ci == 0) {
                edges.add(edge);
            } else {
                NodeJson ng = new NodeJson().setNodeType(3).setNodeCode(from)
                        .setNodeName("条件")
                        .setCoordinate((100 + (depth + 1) * 60) + "," + (80 + nestedGateways.size() * 120));
                ng.setSkipList(List.of(edge,
                        new SkipJson().setNowNodeCode(from).setNextNodeCode(target)
                                .setSkipName("不满足").setSkipType("PASS")));
                nestedGateways.add(ng);
            }
            from = to;
        }
    }

    /**
     * 并行 / 包容分支：分流网关 + 汇合网关对。
     * 并行：全部分支同时执行；包容：条件满足的分支执行（多条件组用派生变量，见类注释）。
     */
    private String buildParallelGateways(FlowStepDto s, String target, BuildCtx ctx, int depth, ChainBuild result) {
        boolean inclusive = "INCLUSIVE".equals(s.getKind());
        String splitGw = ctx.assigner.gatewayCodes.get(s);
        String joinGw = ctx.assigner.joinGatewayCodes.get(s);
        int gwType = inclusive ? 5 : 4;
        List<SkipJson> splitEdges = new ArrayList<>();
        List<NodeJson> block = new ArrayList<>();
        Map<String, List<Map<String, String>>> incGroups = new LinkedHashMap<>();
        boolean hasAlwaysBranch = false;
        if (s.getBranches() != null) {
            for (int bi = 0; bi < s.getBranches().size(); bi++) {
                FlowBranchDto b = s.getBranches().get(bi);
                ChainBuild branchChain = buildSequence(b.getNodes(), joinGw, ctx, depth + 1);
                String branchEntry = branchChain.entry;
                boolean alwaysBranch = !inclusive || b.getGroups() == null || b.getGroups().isEmpty();
                if (inclusive && alwaysBranch && !hasTaskNode(b.getNodes())) {
                    // 包容无条件空分支：不能直接连汇合网关（开始时就会立即生成汇合后任务，
                    // 绕过等待），而是连一个自动通过的合成节点（解析时隐藏，画布上仍显示为空分支）
                    String autoCode = "auto_" + joinGw + "_b" + bi;
                    block.add(syntheticAutoNode(autoCode, joinGw, depth, block.size()));
                    branchEntry = autoCode;
                }
                if (alwaysBranch) {
                    // 并行分支 / 包容无条件分支：无条件边，总是执行
                    splitEdges.add(new SkipJson().setNowNodeCode(splitGw).setNextNodeCode(branchEntry)
                            .setSkipName(b.getName()).setSkipType("PASS"));
                    hasAlwaysBranch = true;
                } else {
                    for (int gi = 0; gi < b.getGroups().size(); gi++) {
                        FlowConditionGroupDto g = b.getGroups().get(gi);
                        List<FlowConditionDto> conds = flattenConditions(g);
                        if (conds.size() == 1) {
                            splitEdges.add(new SkipJson().setNowNodeCode(splitGw).setNextNodeCode(branchEntry)
                                    .setSkipName(b.getName()).setSkipType("PASS")
                                    .setSkipCondition(ctx.exprFor(conds.get(0), splitGw)));
                        } else {
                            // 多条件组：派生变量，原始条件组存 ext
                            String key = "b" + bi + "g" + gi;
                            String varName = "inc_" + splitGw + "_" + key;
                            splitEdges.add(new SkipJson().setNowNodeCode(splitGw).setNextNodeCode(branchEntry)
                                    .setSkipName(b.getName()).setSkipType("PASS")
                                    .setSkipCondition("eq@@" + varName + "|true"));
                            List<Map<String, String>> condMaps = new ArrayList<>();
                            for (FlowConditionDto c : conds) {
                                Map<String, String> cm = new LinkedHashMap<>();
                                cm.put("field", c.getField());
                                cm.put("op", c.getOp());
                                cm.put("value", c.getValue() == null ? "" : c.getValue());
                                if (c.getValues() != null) cm.put("values", String.join(",", c.getValues()));
                                condMaps.add(cm);
                            }
                            incGroups.put(key, condMaps);
                        }
                    }
                }
                block.addAll(branchChain.nodes);
            }
        }
        if (inclusive && !hasAlwaysBranch) {
            // 没有无条件分支时补一条空分支：连一个自动通过的合成节点，由自动推进即时通过，
            // 汇合等待逻辑照常工作。合成节点在解析时会被隐藏，画布上该分支显示为空分支。
            String autoCode = "auto_" + joinGw;
            block.add(syntheticAutoNode(autoCode, joinGw, depth, block.size()));
            splitEdges.add(new SkipJson().setNowNodeCode(splitGw).setNextNodeCode(autoCode)
                    .setSkipName("其他情况").setSkipType("PASS"));
        }
        NodeJson split = new NodeJson().setNodeType(gwType).setNodeCode(splitGw)
                .setNodeName(inclusive ? "包容分支" : "并行分支")
                .setCoordinate((100 + depth * 60) + "," + (80 + result.nodes.size() * 120));
        List<Map<String, String>> splitExt = new ArrayList<>();
        if (!incGroups.isEmpty()) {
            splitExt.add(Map.of("code", "incGroups", "value", Jsons.write(incGroups)));
        }
        String derivedExt = ctx.derivedExtOf(splitGw);
        if (derivedExt != null) {
            try {
                List<Map<String, Object>> list = Jsons.read(derivedExt,
                        new TypeReference<List<Map<String, Object>>>() {
                        });
                if (list != null) {
                    for (Map<String, Object> m : list) {
                        splitExt.add(Map.of("code", String.valueOf(m.get("code")),
                                "value", String.valueOf(m.get("value"))));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (!splitExt.isEmpty()) split.setExt(Jsons.write(splitExt));
        split.setSkipList(splitEdges);
        NodeJson join = new NodeJson().setNodeType(gwType).setNodeCode(joinGw)
                .setNodeName(inclusive ? "包容汇合" : "并行汇合")
                .setCoordinate((100 + (depth + 1) * 60) + "," + (80 + result.nodes.size() * 120));
        join.setSkipList(List.of(new SkipJson().setNowNodeCode(joinGw).setNextNodeCode(target)
                .setSkipName("继续").setSkipType("PASS")));
        block.add(0, split);
        block.add(join);
        result.nodes.addAll(0, block);
        return splitGw;
    }

    /** 包容空分支的合成节点：自动通过，无办理人；解析时隐藏，画布上分支显示为空分支。 */
    private NodeJson syntheticAutoNode(String autoCode, String joinGw, int depth, int index) {
        NodeJson auto = new NodeJson().setNodeType(1).setNodeCode(autoCode)
                .setNodeName("其他情况（自动跳过）")
                .setPermissionFlag("")
                .setNodeRatio("0")
                .setCoordinate((100 + (depth + 1) * 60) + "," + (80 + index * 120));
        auto.setExt(Jsons.write(List.of(
                Map.of("code", "synthetic", "value", "true"),
                Map.of("code", "approvalType", "value", "AUTO_PASS"))));
        auto.setSkipList(List.of(new SkipJson().setNowNodeCode(autoCode).setNextNodeCode(joinGw)
                .setSkipName("通过").setSkipType("PASS")));
        return auto;
    }

    /**
     * 任务节点的 ext（[{"code":..,"value":..}]，WarmFlow 不解析，仅本系统用）：
     * kind（HANDLER / 自动节点）、approvalType、emptyHandler、groupKey（展开链合并用）、
     * 条件模式（conditionMode / conditionApprovers / defaultRule）、按钮、驳回、高级设置（含超时）、
     * 字段权限、自动节点配置（autoConfig）。
     */
    private String nodeExtOf(FlowStepDto s, int chainIndex, int chainSize) {
        List<Map<String, String>> ext = new ArrayList<>();
        if ("HANDLER".equals(s.getKind())) ext.add(Map.of("code", "kind", "value", "HANDLER"));
        if (isAutoKind(s.getKind())) ext.add(Map.of("code", "kind", "value", s.getKind()));
        if (chainSize > 1) {
            String key = ("MULTI_LEVEL_MANAGER".equals(s.getRuleType()) ? "mlm_" : "seq_")
                    + (s.getId() == null ? "" : s.getId());
            ext.add(Map.of("code", "groupKey", "value", key));
            ext.add(Map.of("code", "chainIndex", "value", String.valueOf(chainIndex)));
            ext.add(Map.of("code", "chainSize", "value", String.valueOf(chainSize)));
        }
        if ("APPROVER".equals(s.getKind()) && s.getApprovalType() != null && !"MANUAL".equals(s.getApprovalType())) {
            ext.add(Map.of("code", "approvalType", "value", s.getApprovalType()));
        }
        if (s.getEmptyHandler() != null && !"SKIP".equals(s.getEmptyHandler())) {
            ext.add(Map.of("code", "emptyHandler", "value", s.getEmptyHandler()));
        }
        if (s.getAllowEmptySubmit() != null) {
            ext.add(Map.of("code", "allowEmptySubmit", "value", String.valueOf(s.getAllowEmptySubmit())));
        }
        if (("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind()))
                && s.getConditionMode() != null && !"FIXED".equals(s.getConditionMode())) {
            ext.add(Map.of("code", "conditionMode", "value", s.getConditionMode()));
            if (s.getConditionApprovers() != null) {
                ext.add(Map.of("code", "conditionApprovers", "value", Jsons.write(s.getConditionApprovers())));
            }
            Map<String, Object> def = new LinkedHashMap<>();
            def.put("ruleType", s.getRuleType());
            def.put("role", s.getRole());
            def.put("userIds", s.getUserIds());
            def.put("multiMode", s.getMultiMode());
            def.put("ratioValue", s.getRatioValue());
            def.put("countValue", s.getCountValue());
            def.put("deptLevel", s.getDeptLevel());
            def.put("variableName", s.getVariableName());
            def.put("formField", s.getFormField());
            ext.add(Map.of("code", "defaultRule", "value", Jsons.write(def)));
        }
        if (s.getButtons() != null) {
            ext.add(Map.of("code", "buttons", "value", Jsons.write(s.getButtons())));
        }
        if (s.getRejectConfig() != null) {
            ext.add(Map.of("code", "rejectConfig", "value", Jsons.write(s.getRejectConfig())));
        }
        if (s.getAdvanced() != null) {
            ext.add(Map.of("code", "advanced", "value", Jsons.write(s.getAdvanced())));
        }
        if (s.getFieldPermissions() != null && !s.getFieldPermissions().isEmpty()) {
            ext.add(Map.of("code", "fieldPermissions", "value", Jsons.write(s.getFieldPermissions())));
        }
        if (isAutoKind(s.getKind())) {
            Object cfg = switch (s.getKind()) {
                case "MESSAGE" -> s.getMessage();
                case "EMAIL" -> s.getEmail();
                case "CARD" -> s.getCard();
                case "DATA" -> s.getData();
                case "SCRIPT" -> s.getScript();
                case "SUBFLOW" -> s.getSubflow();
                case "CONNECTOR" -> s.getConnector();
                default -> null;
            };
            if (cfg != null) ext.add(Map.of("code", "autoConfig", "value", Jsons.write(cfg)));
        }
        return ext.isEmpty() ? null : Jsons.write(ext);
    }

    /** 解析节点 ext（[{"code":..,"value":..}]）为 code → value。 */
    public Map<String, String> parseNodeExt(Node node) {
        if (node == null || StrUtil.isBlank(node.getExt())) return Map.of();
        try {
            List<Map<String, Object>> list = Jsons.read(node.getExt(),
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            if (list == null) return Map.of();
            Map<String, String> out = new LinkedHashMap<>();
            for (Map<String, Object> m : list) {
                Object code = m.get("code");
                Object value = m.get("value");
                if (code != null && value != null) out.put(String.valueOf(code), String.valueOf(value));
            }
            return out;
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** 从节点 ext 读一个 JSON 配置对象（code 不存在或解析失败返回 null）。 */
    public <T> T readNodeExtJson(Node node, String code, Class<T> clazz) {
        String json = parseNodeExt(node).get(code);
        if (StrUtil.isBlank(json)) return null;
        return Jsons.read(json, clazz);
    }

    /** 从节点 ext 读一个 JSON 配置对象（泛型 TypeReference 版）。 */
    public <T> T readNodeExtJson(Node node, String code, TypeReference<T> ref) {
        String json = parseNodeExt(node).get(code);
        if (StrUtil.isBlank(json)) return null;
        try {
            return Jsons.read(json, ref);
        } catch (Exception e) {
            return null;
        }
    }

    private String permissionFlagOf(FlowStepDto s, String nodeCode) {
        // 自动节点 / 未设置规则：占位变量（运行时解析为空办理人，由 autoAdvance 处理）
        if (StrUtil.isBlank(s.getRuleType())) {
            return "${systemNode}";
        }
        // 条件模式：办理人由发起时按条件解析写入流程变量 cond_<节点编码>
        if (("APPROVER".equals(s.getKind()) || "HANDLER".equals(s.getKind()))
                && s.getConditionMode() != null && !"FIXED".equals(s.getConditionMode())) {
            return "${cond_" + nodeCode + "}";
        }
        return switch (s.getRuleType()) {
            case "DEPT_MANAGER" -> "${deptManager}";
            case "SUPERIOR" -> "${superior}";
            case "DIRECT_MANAGER" -> "${directManager}";
            case "DEPT_CONTACT" -> "${deptContact}";
            case "SELF" -> "${applicantUserId}";
            case "SELF_SELECT" -> "${selfSelected_" + nodeCode + "}";
            case "FORM_FIELD" -> "${formField_" + (s.getFormField() == null ? "" : s.getFormField()) + "}";
            case "FROM_VARIABLE" -> "${" + s.getVariableName() + "}";
            case "THIRD_PARTY" -> "${thirdParty}";
            case "MULTI_LEVEL_MANAGER" -> "${deptManager}";
            case "ROLE" -> "role:" + s.getRole();
            case "SPECIFIC_USER" -> "user:" + s.getUserIds().get(0);
            case "ANY_ONE", "ALL" -> s.getUserIds().stream()
                    .map(id -> "user:" + id).collect(Collectors.joining("@@"));
            default -> throw new IllegalStateException("未知的审批人规则：" + s.getRuleType());
        };
    }

    /** 一个条件的 WarmFlow 边表达式（原生运算符；contains→like，notContains→notLike）。 */
    private String conditionExpr(FlowConditionDto c) {
        return switch (c.getOp()) {
            case "contains" -> "like@@" + c.getField() + "|" + c.getValue();
            case "notContains" -> "notLike@@" + c.getField() + "|" + c.getValue();
            default -> c.getOp() + "@@" + c.getField() + "|" + c.getValue();
        };
    }

    // ================= WarmFlow 定义 → 步骤模型 =================

    /** 把一个完整定义（含节点/连线）转成编辑模型。 */
    public FlowDefinitionDto toDto(Definition def) {
        FlowDefinitionDto dto = new FlowDefinitionDto();
        dto.setFlowCode(def.getFlowCode());
        dto.setFlowName(def.getFlowName());
        dto.setType(typeOf(def.getFlowCode()));
        dto.setDefinitionId(def.getId());
        dto.setVersion(def.getVersion());
        dto.setIsPublish(def.getIsPublish());
        dto.setUpdatedAt(fmt(def.getUpdateTime()));
        Map<String, Node> byCode = byCodeOf(def);
        Node start = byCode.get("start");
        String entry = start == null ? null : passTarget(start);
        // 开始节点 ext 里的发起节点配置与自动审批规则
        if (start != null) {
            dto.setInitiatorConfig(readNodeExtJson(start, "initiatorConfig", FlowInitiatorDto.class));
            dto.setAutoApproval(readNodeExtJson(start, "autoApproval", FlowAutoApprovalDto.class));
            dto.setOvertimeConvertMode(readNodeExtJson(start, "overtimeConvertMode", String.class));
        }
        ParseCtx ctx = new ParseCtx(byCode, spineCodesFrom(byCode, entry));
        List<FlowStepDto> steps = parseSequence(entry, "end", ctx);
        attachCc(dto, steps, def, byCode, ctx.stepCodes);
        dto.setSteps(steps);
        dto.setNodeCount(countApprovers(steps));
        return dto;
    }

    /** 解析上下文：节点索引 + 主链编码集 + 步骤→节点编码映射。 */
    private static class ParseCtx {
        final Map<String, Node> byCode;
        final Set<String> spine;
        final IdentityHashMap<FlowStepDto, String> stepCodes = new IdentityHashMap<>();
        ParseCtx(Map<String, Node> byCode, Set<String> spine) {
            this.byCode = byCode;
            this.spine = spine;
        }
    }

    /**
     * 主链编码集：从入口沿“正向主线”走到 end。
     * 主线 = 任务节点的 PASS 边；互斥网关的默认边；并行/包容分流网关 → 汇合网关 → 汇合后的边。
     * 用于区分路由分支的“跳转边”（目标在主链上）与条件分支的“分支体”（目标不在主链上）。
     */
    private Set<String> spineCodesFrom(Map<String, Node> byCode, String entry) {
        Set<String> spine = new HashSet<>();
        String cur = entry;
        Set<String> visited = new HashSet<>();
        while (cur != null && !"end".equals(cur) && visited.add(cur)) {
            spine.add(cur);
            Node node = byCode.get(cur);
            if (node == null) break;
            if (node.getNodeType() != null && node.getNodeType() == 1) {
                cur = passTarget(node);
            } else if (NodeType.isGateWay(node.getNodeType())) {
                if (node.getNodeType() == 3) {
                    cur = defaultEdgeTarget(node);
                } else {
                    String join = findJoinCode(node, byCode);
                    if (join == null) break;
                    spine.add(join);
                    cur = passTarget(byCode.get(join));
                }
            } else {
                break;
            }
        }
        spine.add("end");
        return spine;
    }

    private Map<String, Node> byCodeOf(Definition def) {
        Map<String, Node> byCode = new LinkedHashMap<>();
        if (def.getNodeList() != null) {
            for (Node n : def.getNodeList()) byCode.put(n.getNodeCode(), n);
        }
        return byCode;
    }

    /** 解析一条步骤链：从 entry 开始，沿 PASS 跳转走到 stop 为止；遇到网关按类型解析。 */
    private List<FlowStepDto> parseSequence(String entry, String stop, ParseCtx ctx) {
        List<FlowStepDto> steps = new ArrayList<>();
        String cur = entry;
        Set<String> visited = new HashSet<>();
        while (cur != null && !cur.equals(stop) && visited.add(cur)) {
            Node node = ctx.byCode.get(cur);
            if (node == null) break;
            if (NodeType.isGateWay(node.getNodeType())) {
                GatewayParse gp = node.getNodeType() == 3
                        ? parseGateway(node, ctx) : parseParallelGateway(node, ctx);
                steps.add(gp.step);
                cur = gp.rejoin;
            } else if (node.getNodeType() != null && node.getNodeType() == 1) {
                FlowStepDto step = parseTaskNode(node);
                if (step != null) {
                    // 展开链合并：同 groupKey 的连续任务节点合并回一个步骤
                    String gk = parseNodeExt(node).get("groupKey");
                    String next = passTarget(node);
                    if (gk != null) {
                        List<Node> chainNodes = new ArrayList<>();
                        chainNodes.add(node);
                        // 只检查不标记：后继节点留给外层循环处理，避免提前标记导致外层跳过
                        while (next != null && !next.equals(stop) && !visited.contains(next)) {
                            Node nn = ctx.byCode.get(next);
                            if (nn == null || nn.getNodeType() == null || nn.getNodeType() != 1) break;
                            if (!gk.equals(parseNodeExt(nn).get("groupKey"))) break;
                            chainNodes.add(nn);
                            next = passTarget(nn);
                        }
                        if (chainNodes.size() > 1) {
                            step = mergeChainSteps(chainNodes, gk);
                            cur = next;
                            ctx.stepCodes.put(step, node.getNodeCode());
                            steps.add(step);
                            continue;
                        }
                    }
                    ctx.stepCodes.put(step, node.getNodeCode());
                    steps.add(step);
                    cur = next;
                } else {
                    cur = passTarget(node);
                }
            } else {
                break;
            }
        }
        return steps;
    }

    /**
     * 把一条展开链的任务节点合并回一个编辑步骤：
     * mlm_ 链 → 多级主管（级数 = 链长）；seq_ 链 → 依次办理（userIds = 链上各人）。
     * 链上节点名带“（第N级/人）”后缀，合并时去掉。
     */
    private FlowStepDto mergeChainSteps(List<Node> chainNodes, String groupKey) {
        FlowStepDto base = parseTaskNode(chainNodes.get(0));
        if (base == null) return null;
        base.setName(base.getName().replaceAll("（第\\d+[级人]）$", ""));
        base.setGroupKey(groupKey);
        if (groupKey.startsWith("mlm_")) {
            base.setRuleType("MULTI_LEVEL_MANAGER");
            base.setDeptLevel(chainNodes.size());
            base.setUserIds(null);
            base.setRole(null);
            base.setMultiMode("ANY");
        } else if (groupKey.startsWith("seq_")) {
            List<Long> ids = new ArrayList<>();
            for (Node n : chainNodes) {
                String flag = n.getPermissionFlag();
                if (flag != null && flag.startsWith("user:")) {
                    try {
                        ids.add(Long.valueOf(flag.substring("user:".length())));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            base.setRuleType("ANY_ONE");
            base.setUserIds(ids);
            base.setMultiMode("SEQUENTIAL");
        }
        return base;
    }

    private static class GatewayParse {
        FlowStepDto step;
        String rejoin;
    }

    /**
     * 解析一个互斥网关：所有条件边的链末端都在主链上（且是任务节点）→ 路由分支；否则 → 条件分支。
     * 汇合点为默认边的目标。空分支（无节点）的条件边链末端就是汇合点，语义与“跳到下一步的路由”相同，
     * 因此纯空分支网关会被识别为路由分支——行为一致，仅画布上的类型标签不同。
     */
    private GatewayParse parseGateway(Node gateway, ParseCtx ctx) {
        List<Skip> skips = gateway.getSkipList() == null ? List.of() : gateway.getSkipList();
        String rejoin = defaultEdgeTarget(gateway);
        if (rejoin == null) rejoin = "end";
        // 先收集各条件边的 AND 链，再判断类型：所有条件边的链末端都在主链上（且是任务节点）→ 路由分支
        boolean route = false;
        boolean hasCondition = false;
        Map<Skip, AndChain> chains = new IdentityHashMap<>();
        Map<String, Map<String, Object>> derived = readDerivedConds(gateway);
        for (Skip s : skips) {
            if (StrUtil.isNotBlank(s.getSkipCondition())) {
                hasCondition = true;
                chains.put(s, collectAndChain(s, ctx, derived));
            }
        }
        if (hasCondition) {
            route = true;
            for (AndChain ac : chains.values()) {
                Node terminal = ac.entryCode == null ? null : ctx.byCode.get(ac.entryCode);
                if (ac.entryCode == null || terminal == null || terminal.getNodeType() == null
                        || terminal.getNodeType() != 1 || !ctx.spine.contains(ac.entryCode)) {
                    route = false;
                    break;
                }
            }
        }
        if (!hasCondition) route = false;
        FlowStepDto step = new FlowStepDto();
        step.setKind(route ? "ROUTE" : "CONDITION");
        step.setName(route ? "路由分支" : "条件分支");
        List<FlowBranchDto> branches = new ArrayList<>();
        // 条件分支：指向同一分支入口的多条条件边属于同一个分支的多个条件组（组间为“或”），
        // 须合并为一个分支；空分支（入口就是汇合点）和路由分支不合并（各边是独立分支/跳转）。
        Map<String, FlowBranchDto> merged = new LinkedHashMap<>();
        for (Skip s : skips) {
            FlowBranchDto b;
            if (StrUtil.isBlank(s.getSkipCondition())) {
                b = new FlowBranchDto();
                b.setName(StrUtil.isBlank(s.getSkipName()) ? "其他情况" : s.getSkipName());
                b.setGroups(List.of());
                b.setNodes(route ? List.of() : parseSequence(s.getNextNodeCode(), rejoin, ctx));
                branches.add(b);
            } else {
                AndChain ac = chains.get(s);
                String entryCode = ac.entryCode == null ? rejoin : ac.entryCode;
                FlowConditionGroupDto g = new FlowConditionGroupDto();
                g.setConditions(ac.conds);
                if (!route && !rejoin.equals(entryCode) && merged.containsKey(entryCode)) {
                    merged.get(entryCode).getGroups().add(g);
                    continue;
                }
                b = new FlowBranchDto();
                b.setName(StrUtil.isBlank(s.getSkipName()) ? "条件分支" : s.getSkipName());
                b.setGroups(new ArrayList<>(List.of(g)));
                if (route) {
                    b.setNodes(List.of());
                    // 目标步骤由前端按 nodeCode 匹配为 targetStepId
                    b.setTargetNodeCode(entryCode);
                } else {
                    b.setNodes(parseSequence(entryCode, rejoin, ctx));
                    if (!rejoin.equals(entryCode)) merged.put(entryCode, b);
                }
                branches.add(b);
            }
        }
        step.setBranches(branches);
        GatewayParse gp = new GatewayParse();
        gp.step = step;
        gp.rejoin = rejoin;
        return gp;
    }

    /** 沿 AND 嵌套网关链收集一组条件，返回条件列表与链末端的入口节点编码。 */
    private AndChain collectAndChain(Skip first, ParseCtx ctx, Map<String, Map<String, Object>> derived) {
        List<FlowConditionDto> conds = new ArrayList<>();
        conds.add(parseCondition(first.getSkipCondition(), derived));
        Node target = ctx.byCode.get(first.getNextNodeCode());
        while (target != null && NodeType.isGateWay(target.getNodeType()) && target.getNodeType() == 3) {
            Skip cs = firstConditionalSkip(target);
            if (cs == null) break;
            conds.add(parseCondition(cs.getSkipCondition(), derived));
            target = ctx.byCode.get(cs.getNextNodeCode());
        }
        AndChain ac = new AndChain();
        ac.conds = conds;
        ac.entryCode = target == null ? null : target.getNodeCode();
        return ac;
    }

    private static class AndChain {
        List<FlowConditionDto> conds;
        String entryCode;
    }

    /** 从网关节点 ext 读派生条件（varName → {field, op, value, values?}），解析时还原为原始条件。 */
    private Map<String, Map<String, Object>> readDerivedConds(Node gateway) {
        Map<String, String> ext = parseNodeExt(gateway);
        String json = ext.get("derivedConds");
        if (StrUtil.isBlank(json)) return Map.of();
        try {
            Map<String, Map<String, Object>> m = Jsons.read(json,
                    new TypeReference<Map<String, Map<String, Object>>>() {
                    });
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private FlowConditionDto parseCondition(String expr) {
        return parseCondition(expr, Map.of());
    }

    private FlowConditionDto parseCondition(String expr, Map<String, Map<String, Object>> derived) {
        // 形如 gt@@days|3；派生变量形如 eq@@dc_gw1_1|true，需还原为原始条件
        String[] parts = expr.split("@@", 2);
        String op = parts.length > 0 ? parts[0] : "";
        String rest = parts.length > 1 ? parts[1] : "";
        String[] fv = rest.split("\\|", 2);
        String field = fv.length > 0 ? fv[0] : "";
        String value = fv.length > 1 ? fv[1] : "";
        if ("eq".equals(op) && derived != null && derived.containsKey(field) && "true".equals(value)) {
            Map<String, Object> orig = derived.get(field);
            FlowConditionDto c = new FlowConditionDto(
                    String.valueOf(orig.getOrDefault("field", "")),
                    String.valueOf(orig.getOrDefault("op", "")),
                    orig.get("value") == null ? "" : String.valueOf(orig.get("value")));
            Object vs = orig.get("values");
            if (vs instanceof List<?> list) c.setValues(list.stream().map(String::valueOf).toList());
            return c;
        }
        return new FlowConditionDto(field, op, value);
    }

    private Skip firstConditionalSkip(Node gateway) {
        if (gateway.getSkipList() == null) return null;
        for (Skip s : gateway.getSkipList()) {
            if (StrUtil.isNotBlank(s.getSkipCondition())) return s;
        }
        return null;
    }

    /** 任务节点 → 编辑模型步骤；读 ext 识别办理人/自动通过/自动拒绝/转交管理员/自动节点；合成节点返回 null。 */
    private FlowStepDto parseTaskNode(Node node) {
        Map<String, String> ext = parseNodeExt(node);
        if ("true".equals(ext.get("synthetic"))) return null;
        FlowStepDto step = new FlowStepDto();
        step.setNodeCode(node.getNodeCode());
        step.setName(node.getNodeName());
        // 服务层自动节点：kind 在 ext 里，配置在 autoConfig 里
        if (ext.containsKey("kind") && isAutoKind(ext.get("kind"))) {
            step.setKind(ext.get("kind"));
            String cfg = ext.get("autoConfig");
            if (StrUtil.isNotBlank(cfg)) {
                switch (step.getKind()) {
                    case "MESSAGE" -> step.setMessage(Jsons.read(cfg, FlowMessageDto.class));
                    case "EMAIL" -> step.setEmail(Jsons.read(cfg, FlowEmailDto.class));
                    case "CARD" -> step.setCard(Jsons.read(cfg, FlowCardDto.class));
                    case "DATA" -> step.setData(Jsons.read(cfg, FlowDataDto.class));
                    case "SCRIPT" -> step.setScript(Jsons.read(cfg, FlowScriptDto.class));
                    case "SUBFLOW" -> step.setSubflow(Jsons.read(cfg, FlowSubflowDto.class));
                    case "CONNECTOR" -> step.setConnector(Jsons.read(cfg, FlowConnectorDto.class));
                    default -> {
                    }
                }
            }
            return step;
        }
        step.setKind("HANDLER".equals(ext.get("kind")) ? "HANDLER" : "APPROVER");
        step.setApprovalType(ext.getOrDefault("approvalType", "MANUAL"));
        step.setEmptyHandler(ext.getOrDefault("emptyHandler", "SKIP"));
        if (ext.containsKey("allowEmptySubmit")) {
            step.setAllowEmptySubmit(Boolean.parseBoolean(ext.get("allowEmptySubmit")));
        }
        if (ext.containsKey("groupKey")) step.setGroupKey(ext.get("groupKey"));
        // 多人审批方式：nodeRatio 0 或签 / 100 会签 / 数字 票签比例 / passCount=N 指定人数 / sequence 依次审批
        String ratio = node.getNodeRatio();
        if ("100".equals(ratio)) {
            step.setMultiMode("ALL");
        } else if ("0".equals(ratio) || ratio == null) {
            step.setMultiMode("ANY");
        } else if (ratio.startsWith("passCount=")) {
            step.setMultiMode("COUNT");
            try {
                step.setCountValue(Integer.parseInt(ratio.substring("passCount=".length())));
            } catch (NumberFormatException ignored) {
            }
        } else if ("sequence".equals(ratio)) {
            step.setMultiMode("SEQUENTIAL");
        } else if (ratio != null && ratio.matches("\\d+")) {
            step.setMultiMode("RATIO");
            try {
                step.setRatioValue(Integer.parseInt(ratio));
            } catch (NumberFormatException ignored) {
            }
        } else {
            step.setMultiMode("ANY");
        }
        // 条件模式：defaultRule 恢复默认审批人规则，conditionApprovers 恢复条件审批人列表
        if (ext.containsKey("conditionMode")) {
            step.setConditionMode(ext.get("conditionMode"));
            String defJson = ext.get("defaultRule");
            if (StrUtil.isNotBlank(defJson)) {
                Map<String, Object> def = Jsons.read(defJson, new TypeReference<Map<String, Object>>() {
                });
                if (def != null) restoreDefaultRule(step, def);
            }
            String caJson = ext.get("conditionApprovers");
            if (StrUtil.isNotBlank(caJson)) {
                step.setConditionApprovers(Jsons.read(caJson,
                        new TypeReference<List<FlowConditionApproverDto>>() {
                        }));
            }
        } else {
            step.setConditionMode("FIXED");
            parseRuleFromFlag(step, node.getPermissionFlag());
        }
        // 按钮 / 驳回 / 高级设置（含超时）/ 字段权限
        step.setButtons(readNodeExtJson(node, "buttons", FlowButtonsDto.class));
        step.setRejectConfig(readNodeExtJson(node, "rejectConfig", FlowRejectDto.class));
        step.setAdvanced(readNodeExtJson(node, "advanced", FlowAdvancedDto.class));
        String fpJson = ext.get("fieldPermissions");
        if (StrUtil.isNotBlank(fpJson)) {
            step.setFieldPermissions(Jsons.read(fpJson, new TypeReference<List<FlowFieldPermissionDto>>() {
            }));
        }
        return step;
    }

    /** 从 defaultRule JSON 恢复步骤的默认审批人规则字段。 */
    private void restoreDefaultRule(FlowStepDto step, Map<String, Object> def) {
        step.setRuleType(String.valueOf(def.getOrDefault("ruleType", "DEPT_MANAGER")));
        step.setRole(def.get("role") == null ? null : String.valueOf(def.get("role")));
        Object ids = def.get("userIds");
        if (ids instanceof List<?> list) {
            step.setUserIds(list.stream().map(v -> {
                try {
                    return Long.valueOf(String.valueOf(v));
                } catch (NumberFormatException e) {
                    return null;
                }
            }).filter(Objects::nonNull).toList());
        }
        if (def.get("multiMode") != null) step.setMultiMode(String.valueOf(def.get("multiMode")));
        if (def.get("ratioValue") instanceof Number n) step.setRatioValue(n.intValue());
        if (def.get("countValue") instanceof Number n) step.setCountValue(n.intValue());
        if (def.get("deptLevel") instanceof Number n) step.setDeptLevel(n.intValue());
        if (def.get("variableName") != null) step.setVariableName(String.valueOf(def.get("variableName")));
        if (def.get("formField") != null) step.setFormField(String.valueOf(def.get("formField")));
    }

    /** 从 permissionFlag 解析审批人规则（与 permissionFlagOf 互逆）。 */
    private void parseRuleFromFlag(FlowStepDto step, String flag) {
        if ("${deptManager}".equals(flag)) {
            step.setRuleType("DEPT_MANAGER");
        } else if ("${superior}".equals(flag)) {
            step.setRuleType("SUPERIOR");
        } else if ("${directManager}".equals(flag)) {
            step.setRuleType("DIRECT_MANAGER");
        } else if ("${deptContact}".equals(flag)) {
            step.setRuleType("DEPT_CONTACT");
        } else if ("${applicantUserId}".equals(flag)) {
            step.setRuleType("SELF");
        } else if ("${thirdParty}".equals(flag)) {
            step.setRuleType("THIRD_PARTY");
        } else if (flag != null && flag.startsWith("${selfSelected_")) {
            step.setRuleType("SELF_SELECT");
        } else if (flag != null && flag.startsWith("${formField_") && flag.endsWith("}")) {
            step.setRuleType("FORM_FIELD");
            step.setFormField(flag.substring("${formField_".length(), flag.length() - 1));
        } else if (flag != null && flag.startsWith("${") && flag.endsWith("}")) {
            step.setRuleType("FROM_VARIABLE");
            step.setVariableName(flag.substring(2, flag.length() - 1));
        } else if (flag != null && flag.startsWith("role:")) {
            step.setRuleType("ROLE");
            step.setRole(flag.substring("role:".length()));
        } else if (StrUtil.isNotBlank(flag)) {
            List<Long> ids = Arrays.stream(flag.split("@@"))
                    .map(p -> p.startsWith("user:") ? p.substring("user:".length()) : p)
                    .map(p -> {
                        try {
                            return Long.valueOf(p);
                        } catch (NumberFormatException e) {
                            return null;
                        }
                    })
                    .filter(Objects::nonNull).toList();
            step.setUserIds(ids);
            if (ids.size() == 1) {
                step.setRuleType("SPECIFIC_USER");
            } else {
                step.setRuleType("ALL".equals(step.getMultiMode()) ? "ALL" : "ANY_ONE");
            }
        } else {
            step.setRuleType("SPECIFIC_USER");
            step.setUserIds(List.of());
        }
    }

    /** 解析并行/包容分流网关：分支链路汇合于汇合网关；汇合点为汇合网关的唯一后继。 */
    private GatewayParse parseParallelGateway(Node split, ParseCtx ctx) {
        boolean inclusive = split.getNodeType() == 5;
        String joinCode = findJoinCode(split, ctx.byCode);
        String rejoin = joinCode == null ? "end" : passTarget(ctx.byCode.get(joinCode));
        if (rejoin == null) rejoin = "end";
        Map<String, List<Map<String, String>>> incGroups = readIncGroups(split);
        Map<String, Map<String, Object>> derived = readDerivedConds(split);
        FlowStepDto step = new FlowStepDto();
        step.setKind(inclusive ? "INCLUSIVE" : "PARALLEL");
        step.setName(inclusive ? "包容分支" : "并行分支");
        // 同一分支入口的多条边（包容多条件组）合并为一个分支
        LinkedHashMap<String, List<Skip>> byEntry = new LinkedHashMap<>();
        List<Skip> skips = split.getSkipList() == null ? List.of() : split.getSkipList();
        for (Skip s : skips) byEntry.computeIfAbsent(s.getNextNodeCode(), k -> new ArrayList<>()).add(s);
        List<FlowBranchDto> branches = new ArrayList<>();
        for (Map.Entry<String, List<Skip>> e : byEntry.entrySet()) {
            String entry = e.getKey();
            List<Skip> edges = e.getValue();
            FlowBranchDto b = new FlowBranchDto();
            b.setName(StrUtil.isBlank(edges.get(0).getSkipName())
                    ? (inclusive ? "包容分支" : "并行分支") : edges.get(0).getSkipName());
            if (joinCode != null && joinCode.equals(entry)) {
                // 直达汇合点的边：隐式空分支（旧定义兼容）
                b.setGroups(List.of());
                b.setNodes(List.of());
            } else {
                b.setNodes(parseSequence(entry, joinCode == null ? "end" : joinCode, ctx));
                if (inclusive) {
                    List<FlowConditionGroupDto> groups = new ArrayList<>();
                    for (Skip s : edges) {
                        if (StrUtil.isNotBlank(s.getSkipCondition())) {
                            groups.add(parseIncEdgeCondition(s.getSkipCondition(), split.getNodeCode(), incGroups, derived));
                        }
                    }
                    b.setGroups(groups);
                } else {
                    b.setGroups(List.of());
                }
            }
            branches.add(b);
        }
        step.setBranches(branches);
        GatewayParse gp = new GatewayParse();
        gp.step = step;
        gp.rejoin = rejoin;
        return gp;
    }

    /** 从分流网关出发沿分支链路找同类型汇合网关（分支内只有任务节点与串行网关）。 */
    private String findJoinCode(Node splitGateway, Map<String, Node> byCode) {
        Set<String> visited = new HashSet<>();
        Queue<String> q = new ArrayDeque<>();
        if (splitGateway.getSkipList() != null) {
            for (Skip s : splitGateway.getSkipList()) q.add(s.getNextNodeCode());
        }
        while (!q.isEmpty()) {
            String code = q.poll();
            if (code == null || !visited.add(code)) continue;
            Node n = byCode.get(code);
            if (n == null) continue;
            if (n.getNodeType() != null && n.getNodeType().equals(splitGateway.getNodeType())) return code;
            if (n.getNodeType() != null && n.getNodeType() == 1) {
                q.add(passTarget(n));
            } else if (NodeType.isGateWay(n.getNodeType())) {
                q.add(defaultEdgeTarget(n));
            }
        }
        return null;
    }

    /** 互斥网关的默认边目标（无条件边）；没有则取第一条边。 */
    private String defaultEdgeTarget(Node gateway) {
        if (gateway.getSkipList() == null) return null;
        for (Skip s : gateway.getSkipList()) {
            if (StrUtil.isBlank(s.getSkipCondition())) return s.getNextNodeCode();
        }
        return gateway.getSkipList().isEmpty() ? null : gateway.getSkipList().get(0).getNextNodeCode();
    }

    /** 从分流网关 ext 读回包容多条件组的原始条件（键 b<分支>g<组> → 条件列表）。 */
    private Map<String, List<Map<String, String>>> readIncGroups(Node split) {
        Map<String, String> ext = parseNodeExt(split);
        if (!ext.containsKey("incGroups")) return Map.of();
        try {
            Map<String, List<Map<String, String>>> m = Jsons.read(ext.get("incGroups"),
                    new TypeReference<Map<String, List<Map<String, String>>>>() {
                    });
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** 包容分支的一条条件边 → 一个条件组（派生变量边从 ext 读回原始条件组；非原生运算符边从 derivedConds 还原）。 */
    private FlowConditionGroupDto parseIncEdgeCondition(String cond, String splitCode,
            Map<String, List<Map<String, String>>> incGroups,
            Map<String, Map<String, Object>> derived) {
        String prefix = "eq@@inc_" + splitCode + "_";
        if (cond.startsWith(prefix) && cond.endsWith("|true")) {
            String key = cond.substring(prefix.length(), cond.length() - "|true".length());
            List<Map<String, String>> condMaps = incGroups.get(key);
            if (condMaps != null) {
                FlowConditionGroupDto g = new FlowConditionGroupDto();
                List<FlowConditionDto> conds = new ArrayList<>();
                for (Map<String, String> m : condMaps) {
                    FlowConditionDto c = new FlowConditionDto(m.get("field"), m.get("op"), m.get("value"));
                    if (m.get("values") != null) {
                        c.setValues(Arrays.asList(m.get("values").split(",")));
                    }
                    conds.add(c);
                }
                g.setConditions(conds);
                return g;
            }
        }
        FlowConditionGroupDto g = new FlowConditionGroupDto();
        g.setConditions(List.of(parseCondition(cond, derived)));
        return g;
    }

    /** 把抄送配置按触发位置插回步骤列表（start→最前；节点编码→该节点之后；end→最后）。 */
    private void attachCc(FlowDefinitionDto dto, List<FlowStepDto> steps, Definition def,
                          Map<String, Node> byCode, IdentityHashMap<FlowStepDto, String> stepCodes) {
        List<CcEntry> ccList = parseCcList(def);
        if (ccList.isEmpty()) return;
        for (CcEntry cc : ccList) {
            FlowStepDto ccStep = new FlowStepDto();
            ccStep.setKind("CC");
            ccStep.setName(cc.name);
            ccStep.setUserIds(cc.userIds);
            if ("start".equals(cc.after)) {
                steps.add(0, ccStep);
            } else if ("end".equals(cc.after)) {
                steps.add(ccStep);
            } else if (!insertCcAfter(steps, cc.after, ccStep, stepCodes)) {
                steps.add(ccStep);
            }
        }
    }

    private boolean insertCcAfter(List<FlowStepDto> steps, String nodeCode, FlowStepDto ccStep,
                                  IdentityHashMap<FlowStepDto, String> stepCodes) {
        for (int i = 0; i < steps.size(); i++) {
            FlowStepDto s = steps.get(i);
            if (nodeCode.equals(stepCodes.get(s))) {
                steps.add(i + 1, ccStep);
                return true;
            }
            if (s.getBranches() != null) {
                for (FlowBranchDto b : s.getBranches()) {
                    if (insertCcAfter(b.getNodes(), nodeCode, ccStep, stepCodes)) return true;
                }
            }
        }
        return false;
    }

    private String passTarget(Node node) {
        if (node.getSkipList() == null) return null;
        for (Skip s : node.getSkipList()) {
            if ("PASS".equals(s.getSkipType()) || StrUtil.isBlank(s.getSkipType())) {
                return s.getNextNodeCode();
            }
        }
        return node.getSkipList().isEmpty() ? null : node.getSkipList().get(0).getNextNodeCode();
    }

    // ================= 小工具 =================

    /** importJson/importDef 不写 activityStatus，启动/提交时会 NPE；补成激活（与种子逻辑一致）。 */
    private void ensureActivity(Long definitionId) {
        Definition d = defService().getById(definitionId);
        if (d != null && !Integer.valueOf(1).equals(d.getActivityStatus())) {
            d.setActivityStatus(1);
            defService().updateById(d);
        }
    }

    private Definition pickCurrent(List<Definition> all) {
        if (all == null || all.isEmpty()) return null;
        for (Definition d : all) {
            if (Integer.valueOf(1).equals(d.getIsPublish())) return d;
        }
        all.sort((a, b) -> Integer.compare(parseVersion(b.getVersion()), parseVersion(a.getVersion())));
        return all.get(0);
    }

    /** 最新草稿版本：isPublish=0 且版本号高于已发布版本；旧版本被取消发布（0）或已失效（9）都不算草稿。 */
    private Definition latestUnpublished(List<Definition> all) {
        if (all == null) return null;
        int publishedVersion = 0;
        for (Definition d : all) {
            if (Integer.valueOf(1).equals(d.getIsPublish())) {
                publishedVersion = Math.max(publishedVersion, parseVersion(d.getVersion()));
            }
        }
        Definition latest = null;
        for (Definition d : all) {
            if (!Integer.valueOf(0).equals(d.getIsPublish())) continue;
            int v = parseVersion(d.getVersion());
            if (v <= publishedVersion) continue;
            if (latest == null || v > parseVersion(latest.getVersion())) latest = d;
        }
        return latest;
    }

    private int parseVersion(String v) {
        try {
            return Integer.parseInt(v);
        } catch (Exception e) {
            return 0;
        }
    }

    private String fmt(Date d) {
        if (d == null) return null;
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
    }

    public static String flowCodeOf(String type) {
        return switch (type == null ? "" : type) {
            case "LEAVE" -> "leave-approval";
            case "OVERTIME" -> "overtime-approval";
            case "TRIP" -> "trip-approval";
            case "MAKEUP" -> "makeup-approval";
            default -> throw new IllegalStateException("未知的申请类型：" + type);
        };
    }

    public static String typeOf(String flowCode) {
        return switch (flowCode == null ? "" : flowCode) {
            case "leave-approval" -> "LEAVE";
            case "overtime-approval" -> "OVERTIME";
            case "trip-approval" -> "TRIP";
            case "makeup-approval" -> "MAKEUP";
            case "marriage-approval", "maternity-approval", "bereavement-approval" -> "LEAVE";
            default -> null;
        };
    }

    public static String flowNameOf(String flowCode) {
        return switch (flowCode == null ? "" : flowCode) {
            case "leave-approval" -> "请假审批";
            case "overtime-approval" -> "加班审批";
            case "trip-approval" -> "出差审批";
            case "makeup-approval" -> "补卡审批";
            case "marriage-approval" -> "婚假审批";
            case "maternity-approval" -> "产假审批";
            case "bereavement-approval" -> "丧假审批";
            default -> flowCode;
        };
    }
}
