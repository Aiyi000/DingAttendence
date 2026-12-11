package com.attendance.workflow;

import org.dromara.warm.flow.core.entity.Definition;
import org.dromara.warm.flow.core.service.DefService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 流程定义种子：启动时把 resources/flow/*.json 的 7 个审批流导入 WarmFlow 并发布。
 * 幂等：某 flowCode 已有已发布版本时跳过（不重复导入）；只有草稿时发布该草稿。
 * 注意：流程定义改动后如需更新版本，删除旧定义或在 WarmFlow 设计器里另存新版，
 * 本种子只负责“首次没有时导入”，不做版本升级。
 */
@Component
@Order(20)
public class WarmFlowDefinitionSeeder implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(WarmFlowDefinitionSeeder.class);
    private static final List<String> FLOW_CODES = List.of(
            "leave-approval", "overtime-approval", "trip-approval", "makeup-approval",
            "marriage-approval", "maternity-approval", "bereavement-approval");

    private final DefService defService;

    WarmFlowDefinitionSeeder(DefService defService) { this.defService = defService; }

    @Override
    public void run(String... args) {
        for (String flowCode : FLOW_CODES) {
            try {
                seedOne(flowCode);
            } catch (Exception e) {
                // 流程定义是审批功能的前提：导入失败必须让启动失败，不能静默留下一个没有流程的应用
                throw new IllegalStateException("导入流程定义失败：" + flowCode, e);
            }
        }
    }

    private void seedOne(String flowCode) throws Exception {
        Definition published = defService.getPublishByFlowCode(flowCode);
        if (published != null) {
            // importJson 不写 activityStatus（DefJson.copyDef 不复制该字段），
            // 而 InsService.start 会对它做 .equals 判空：旧库里已导入的定义需补成“激活”
            ensureActivity(published);
            log.info("流程定义已存在（已发布）：{}，跳过导入", flowCode);
            return;
        }
        List<Definition> existing = defService.getByFlowCode(flowCode);
        if (existing != null && !existing.isEmpty()) {
            Definition draft = existing.get(existing.size() - 1);
            ensureActivity(draft);
            defService.publish(draft.getId());
            log.info("流程定义已有草稿，已发布：{}（id={}）", flowCode, draft.getId());
            return;
        }
        String json = new ClassPathResource("flow/" + flowCode + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
        Definition def = defService.importJson(json);
        ensureActivity(def);
        defService.publish(def.getId());
        log.info("流程定义已导入并发布：{}（id={}）", flowCode, def.getId());
    }

    /**
     * 把流程定义置为“激活”（activityStatus=1）。
     * 原因：WarmFlow 1.8.9 的 importJson → DefJson.copyDef 不复制 activityStatus，
     * publish() 也只改 isPublish；activityStatus 为 null 时 InsService.start()
     * 在 {@code definition.getActivityStatus().equals(...)} 处直接 NPE。
     */
    private void ensureActivity(Definition def) {
        if (def == null) return;
        if (!Integer.valueOf(1).equals(def.getActivityStatus())) {
            def.setActivityStatus(1);
            defService.updateById(def);
        }
    }
}
