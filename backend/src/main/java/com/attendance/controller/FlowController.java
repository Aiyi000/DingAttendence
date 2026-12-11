package com.attendance.controller;

import com.attendance.service.PermissionService;
import com.attendance.workflow.FlowDefinitionDto;
import com.attendance.workflow.FlowDefinitionService;
import com.attendance.workflow.FlowVersionDto;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 流程自定义接口：定义读接口（列表/详情/版本）仅 ADMIN 与 HR 可查看，
 * 写接口（新建/编辑/发布/停用/启用/删除/脚本测试）仅 ADMIN；
 * HR 的写操作还会被拦截器统一拦下。
 * 例外（提交申请表单共用，不属于设计器读接口，登录用户可用）：
 * {@code /{flowCode}/self-select-nodes} 与 {@code /{flowCode}/preview}。
 * 流程定义本身就是 WarmFlow 定义（DefService / 定义 JSON 模型），
 * 本接口只做步骤模型 ⇄ WarmFlow 定义的互转，不另建流程模型。
 */
@RestController
@RequestMapping("/api/flows")
public class FlowController {
    private final FlowDefinitionService flowService;
    private final PermissionService permission;

    FlowController(FlowDefinitionService flowService, PermissionService permission) {
        this.flowService = flowService;
        this.permission = permission;
    }

    /** 全部 4 类流程的当前定义（含版本与发布状态）。仅管理员与人事可查看；写操作仍仅管理员。 */
    @GetMapping
    public List<FlowDefinitionDto> list() {
        permission.requireAdminOrHr();
        return flowService.listAll();
    }

    /** 某流程的当前定义。仅管理员与人事可查看。 */
    @GetMapping("/{flowCode}")
    public FlowDefinitionDto get(@PathVariable("flowCode") String flowCode) {
        permission.requireAdminOrHr();
        return flowService.getByFlowCode(flowCode);
    }

    /** 按定义 id 取某版本（用于编辑已有草稿）。仅管理员与人事可查看。 */
    @GetMapping("/by-id/{id}")
    public FlowDefinitionDto getById(@PathVariable("id") Long id) {
        permission.requireAdminOrHr();
        return flowService.getById(id);
    }

    /** 某流程的全部版本。仅管理员与人事可查看。 */
    @GetMapping("/{flowCode}/versions")
    public List<FlowVersionDto> versions(@PathVariable("flowCode") String flowCode) {
        permission.requireAdminOrHr();
        return flowService.versions(flowCode);
    }

    /** 某流程已发布版本里的“发起人自选”节点（编码 → 节点名），供提交表单渲染选人框。 */
    @GetMapping("/{flowCode}/self-select-nodes")
    public Map<String, String> selfSelectNodes(@PathVariable("flowCode") String flowCode) {
        return flowService.selfSelectNodes(flowCode);
    }

    /**
     * 流程预览（设计器“测试”与提交表单共用）：按当前申请人（或给定示例值）解析已发布流程，
     * 返回每一步的办理人与分支命中情况；抄送人不出现在预览里。
     */
    @GetMapping("/{flowCode}/preview")
    public Map<String, Object> preview(@PathVariable("flowCode") String flowCode,
                                       @RequestParam(value = "days", required = false) Double days,
                                       @RequestParam(value = "hours", required = false) Double hours,
                                       @RequestParam(value = "subType", required = false) String subType,
                                       @RequestParam(value = "dept", required = false) String dept) {
        return flowService.preview(flowCode, days, hours, subType, dept, permission.me().userId());
    }

    /** 脚本节点测试运行：用安全子集解释器执行脚本，返回 output 写入的变量（设计器用）。 */
    @PostMapping("/{flowCode}/test-script")
    public Map<String, Object> testScript(@PathVariable("flowCode") String flowCode,
                                          @RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        String script = body == null ? null : String.valueOf(body.get("script"));
        @SuppressWarnings("unchecked")
        Map<String, Object> input = body == null ? Map.of()
                : (Map<String, Object>) body.getOrDefault("input", Map.of());
        return flowService.testScript(script, input);
    }

    /** 停用已发布流程（版本状态变为“已停用”；运行中实例不受影响）。 */
    @PostMapping("/{id}/disable")
    public FlowDefinitionDto disable(@PathVariable("id") Long id) {
        permission.requireAdmin();
        return flowService.disableFlow(id);
    }

    /** 重新启用已停用的流程。 */
    @PostMapping("/{id}/enable")
    public FlowDefinitionDto enable(@PathVariable("id") Long id) {
        permission.requireAdmin();
        return flowService.enableFlow(id);
    }

    /** 新建流程（仅用于尚无定义的申请类型）。 */
    @PostMapping
    public FlowDefinitionDto create(@RequestBody FlowDefinitionDto dto) {
        permission.requireAdmin();
        return flowService.createFlow(dto);
    }

    /**
     * 编辑：definitionId 指向已发布版本时创建新草稿版本；
     * 指向草稿版本时原地更新该草稿。
     */
    @PutMapping("/{id}")
    public FlowDefinitionDto updateDraft(@PathVariable("id") Long id, @RequestBody FlowDefinitionDto dto) {
        permission.requireAdmin();
        return flowService.updateDraft(id, dto);
    }

    /** 发布某版本（新版本生效，运行中实例继续走旧版本）。 */
    @PostMapping("/{id}/publish")
    public FlowDefinitionDto publish(@PathVariable("id") Long id) {
        permission.requireAdmin();
        return flowService.publish(id);
    }

    /** 取消发布（仅当该版本没有任何流程实例时 WarmFlow 才允许）。 */
    @PostMapping("/{id}/unpublish")
    public FlowDefinitionDto unpublish(@PathVariable("id") Long id) {
        permission.requireAdmin();
        return flowService.unpublish(id);
    }

    /** 删除草稿版本。 */
    @DeleteMapping("/{id}")
    public Map<String, Object> deleteDraft(@PathVariable("id") Long id) {
        permission.requireAdmin();
        flowService.deleteDraft(id);
        return Map.of("ok", true);
    }
}
