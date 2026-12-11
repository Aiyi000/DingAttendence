package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.model.Approval;
import com.attendance.service.ApprovalService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 审批申请接口（WarmFlow 引擎驱动）。
 * 提交/审批/驳回/撤销的操作日志由 @OperationLog 切面记录；
 * 业务副作用（请假扣余额、补卡写回）由 AttendanceFlowListener 在流程完成时执行。
 */
@RestController
@RequestMapping("/api/approvals")
public class ApprovalController {
    private final ApprovalService service;

    ApprovalController(ApprovalService service) { this.service = service; }

    /** 提交申请：{type, subType, startTime, endTime, durationHours, reason, makeupDate?, punchTime?} */
    @PostMapping
    @OperationLog(module = "审批", action = "提交申请", detail = "提交{0.type}申请（{0.subType}）", deptExpr = "return.deptName")
    public Approval submit(@RequestBody Approval input) {
        return service.submit(input);
    }

    /** 列表：scope=mine（我的）| pending（待我审批）| all（全部，HR/ADMIN；部门负责人看本部门+自己的）。
     * month 可选（YYYY-MM）：按申请的起止月份筛选（补卡的起止时间就是补卡时间）。 */
    @GetMapping
    public Page<Approval> list(@RequestParam(value = "scope", defaultValue = "mine") String scope,
                               @RequestParam(value = "page", defaultValue = "1") long page,
                               @RequestParam(value = "size", defaultValue = "10") long size,
                               @RequestParam(value = "month", required = false) String month) {
        return service.list(scope, page, size, month);
    }

    /** 详情：申请单 + WarmFlow 历史任务时间线。 */
    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable("id") Long id) {
        return service.detail(id);
    }

    /** 批准当前环节（taskId 可选：并行分支下指定要批的待办）。 */
    @PostMapping("/{id}/approve")
    @OperationLog(module = "审批", action = "审批通过", detail = "审批通过申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Approval approve(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, String> body) {
        String comment = body == null ? null : body.get("comment");
        Long taskId = body == null || body.get("taskId") == null ? null : Long.valueOf(body.get("taskId"));
        return service.approve(id, comment, taskId);
    }

    /** 驳回：任一步驳回即结束流程（taskId 可选：并行分支下指定要驳的待办）。 */
    @PostMapping("/{id}/reject")
    @OperationLog(module = "审批", action = "审批驳回", detail = "驳回申请单 {0}：{1.comment}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Approval reject(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, String> body) {
        String comment = body == null ? null : body.get("comment");
        Long taskId = body == null || body.get("taskId") == null ? null : Long.valueOf(body.get("taskId"));
        return service.reject(id, comment, taskId);
    }

    /** 办理：办理人节点由办理人提交业务动作，流程继续（taskId 可选）。 */
    @PostMapping("/{id}/handle")
    @OperationLog(module = "审批", action = "办理", detail = "办理申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Approval handle(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, String> body) {
        String comment = body == null ? null : body.get("comment");
        Long taskId = body == null || body.get("taskId") == null ? null : Long.valueOf(body.get("taskId"));
        return service.handle(id, comment, taskId);
    }

    /** 撤销：仅申请人本人在待审批时可撤销。 */
    @PostMapping("/{id}/cancel")
    @OperationLog(module = "审批", action = "撤销申请", detail = "撤销申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Approval cancel(@PathVariable("id") Long id) {
        return service.cancel(id);
    }

    /** 转交：当前办理人把待办转给另一人（{toUserId, comment, taskId?}）。 */
    @PostMapping("/{id}/transfer")
    @OperationLog(module = "审批", action = "转交", detail = "转交申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Map<String, Object> transfer(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        Long taskId = body == null ? null : longOf(body, "taskId");
        Long toUserId = body == null ? null : longOf(body, "toUserId");
        String comment = body == null ? null : strOf(body, "comment");
        return service.transfer(id, taskId, toUserId, comment);
    }

    /** 加签：当前办理人增加办理人（{userIds: [], comment, taskId?}）。 */
    @PostMapping("/{id}/add-sign")
    @OperationLog(module = "审批", action = "加签", detail = "加签申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Map<String, Object> addSign(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        Long taskId = body == null ? null : longOf(body, "taskId");
        String comment = body == null ? null : strOf(body, "comment");
        java.util.List<Long> userIds = new java.util.ArrayList<>();
        if (body != null && body.get("userIds") instanceof java.util.List<?> list) {
            for (Object o : list) {
                if (o != null) userIds.add(Long.valueOf(String.valueOf(o)));
            }
        }
        return service.addSign(id, taskId, userIds, comment);
    }

    /** 退回：当前办理人把申请退回指定节点重走（{targetNodeCode, comment, taskId?}；未指定目标则退回上一环节）。 */
    @PostMapping("/{id}/return")
    @OperationLog(module = "审批", action = "退回", detail = "退回申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Map<String, Object> returnToNode(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        Long taskId = body == null ? null : longOf(body, "taskId");
        String targetNodeCode = body == null ? null : strOf(body, "targetNodeCode");
        String comment = body == null ? null : strOf(body, "comment");
        return service.returnToNode(id, taskId, targetNodeCode, comment);
    }

    /** 评论：在申请单上留言（{comment}）。 */
    @PostMapping("/{id}/comment")
    public Map<String, Object> addComment(@PathVariable("id") Long id, @RequestBody(required = false) Map<String, Object> body) {
        String comment = body == null ? null : strOf(body, "comment");
        return service.addComment(id, comment);
    }

    /** 存草稿：只建申请单，不启动流程实例。 */
    @PostMapping("/draft")
    public Approval saveDraft(@RequestBody Approval input) {
        return service.saveDraft(input);
    }

    /** 提交草稿：按草稿内容启动流程实例。 */
    @PostMapping("/{id}/submit-draft")
    @OperationLog(module = "审批", action = "提交申请", detail = "提交草稿申请单 {0}", targetType = "APPROVAL", targetIdExpr = "0", deptExpr = "return.deptName")
    public Approval submitDraft(@PathVariable("id") Long id) {
        return service.submitDraft(id);
    }

    private static Long longOf(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : Long.valueOf(String.valueOf(v));
    }

    private static String strOf(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
