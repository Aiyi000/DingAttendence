<template>
  <div class="flow-page">
    <header class="flow-header" :inert="expanded">
      <p class="flow-kicker">审批管理</p>
      <h2>流程自定义</h2>
      <p class="flow-intro">配置审批节点与流转规则。新申请使用最新发布版本，在途申请不受影响。</p>
      <el-tabs v-model="activeType" class="flow-tabs" @tab-change="switchType">
        <el-tab-pane v-for="t in FLOW_TYPES" :key="t.type" :name="t.type" :label="t.label" />
      </el-tabs>
    </header>

    <section v-if="flow" class="flow-version" aria-label="当前流程版本" :inert="expanded">
      <div class="flow-bar">
        <div class="flow-version-info">
          <div class="flow-version-title">
            <h3>{{ flow.flowName }}</h3>
            <el-tag size="small" :type="flow.isPublish === 1 ? 'success' : 'warning'">{{ flow.isPublish === 1 ? '已发布' : '草稿' }}</el-tag>
            <el-tag size="small" effect="plain" :type="versionStateType(flowVersionState)">{{ VERSION_STATE_LABEL[flowVersionState] }}</el-tag>
          </div>
          <p class="flow-version-meta">版本 v{{ flow.version }} · 更新于 {{ flow.updatedAt || '—' }}</p>
        </div>
        <div class="flow-actions">
          <el-button size="small" @click="openVersions">版本历史</el-button>
          <el-button v-if="!readOnly" size="small" @click="openTest">测试</el-button>
          <el-button v-if="!readOnly" type="primary" plain size="small" :loading="saving" @click="saveDraft">保存草稿</el-button>
          <el-button v-if="!readOnly" type="primary" size="small" :loading="saving" @click="publishFlow">发布</el-button>
        </div>
      </div>
      <p v-if="readOnly" class="version-note">当前为人事角色，仅可查看流程定义，不能保存、发布或修改流程。</p>
      <p v-else-if="flow.isPublish === 1" class="version-note">保存已发布的流程会创建新版本草稿。</p>
      <p v-else class="version-note">保存会更新当前草稿，发布后才对新申请生效。</p>
    </section>
    <p v-if="totalNodeCount > 100" class="warn-box" role="alert">节点总数已超过 100 上限，请删除部分节点后再保存。</p>
    <p v-else-if="nearNodeLimit" class="warn-box" role="status">节点总数接近 100 上限（当前 {{ totalNodeCount }}），请注意精简流程。</p>

    <div v-if="flow" class="designer" :class="{ readonly: readOnly, 'is-expanded': expanded }" @keydown.esc="onWorkspaceEscape">
      <section class="canvas-frame" aria-labelledby="flow-canvas-title">
        <header class="canvas-toolbar">
          <div class="canvas-heading">
            <el-icon class="canvas-heading-icon" aria-hidden="true"><Connection /></el-icon>
            <div>
              <h3 id="flow-canvas-title">流程画布</h3>
              <span class="muted" :class="{ 'count-warn': nearNodeLimit, 'count-over': totalNodeCount > 100 }">节点 {{ totalNodeCount }} / 100</span>
            </div>
          </div>
          <div class="canvas-tools">
            <div class="zoom-controls" role="group" aria-label="画布缩放">
              <button type="button" aria-label="缩小" title="缩小" :disabled="zoom === ZOOM_OPTIONS[0]" @click="changeZoom(-1)"><Minus aria-hidden="true" /></button>
              <output aria-label="当前缩放比例">{{ zoom }}%</output>
              <button type="button" aria-label="放大" title="放大" :disabled="zoom === ZOOM_OPTIONS.at(-1)" @click="changeZoom(1)"><Plus aria-hidden="true" /></button>
            </div>
            <button type="button" class="canvas-tool" :disabled="zoom === 100" @click="zoom = 100">恢复 100%</button>
            <button type="button" class="canvas-tool" @click="backToStart"><Aim aria-hidden="true" />回到起点</button>
            <button type="button" class="canvas-tool jump-to-settings" @click="focusSettings">查看节点设置</button>
            <button ref="expandButton" type="button" class="canvas-tool expand-tool" :title="expanded ? '按 Esc 退出全屏' : '展开工作区'" @click="setExpanded(!expanded)">
              <component :is="expanded ? Close : FullScreen" aria-hidden="true" />{{ expanded ? '退出全屏' : '全屏' }}
            </button>
          </div>
        </header>
        <div ref="canvasViewport" class="canvas-viewport" tabindex="0" aria-label="可滚动流程画布">
          <div class="canvas" :style="{ zoom: zoom / 100 }">
        <!-- 发起人（固定开始节点） -->
        <div class="flow-node initiator" :class="{ selected: sel && sel.target === 'initiator' }" @click="selectInitiator">
          <div class="node-head">
            <span class="node-icon" style="--node-color:var(--accent)"><Avatar aria-hidden="true" /></span>
          </div>
          <button type="button" class="node-title" :aria-pressed="sel?.target === 'initiator'" @click.stop="selectInitiator">发起人</button>
          <div class="node-sub">{{ initiatorSub }}</div>
        </div>
        <FlowInsertControl v-bind="insertControlProps(flow.steps, 0)" @toggle="togglePlus(flow.steps, 0)" @insert="insertStep(flow.steps, 0, $event)" />
        <template v-for="(step, i) in flow.steps" :key="step.id">
          <!-- 简单节点：审批人 / 办理人 / 抄送人 / 消息 / 邮件 / 卡片 / 数据 / 脚本 / 子流程 / 连接器 -->
          <div v-if="!isBranch(step)" class="flow-node" :class="{ selected: isSelectedNode(step) }" :draggable="!readOnly"
            @click="selectStep(step)" @dragstart="onDragStart(flow.steps, i, $event)" @dragover.prevent @drop="onDrop(flow.steps, i)" @dragend="dragState = null">
            <div class="node-head">
              <span class="node-icon" :style="{ '--node-color': KIND_META[step.kind].color }"><component :is="KIND_META[step.kind].icon" aria-hidden="true" /></span>
              <FlowNodeActions v-if="!readOnly" can-move :first="i === 0" :last="i === flow.steps.length - 1" @move="moveNode(flow.steps, i, $event)" @remove="deleteNode(flow.steps, i)" />
            </div>
            <button type="button" class="node-title" :aria-pressed="isSelectedNode(step)" @click.stop="selectStep(step)">{{ step.name }}</button>
            <div class="node-badges"><el-tag size="small">{{ KIND_META[step.kind].label }}</el-tag></div>
            <div class="node-sub">{{ nodeSub(step) }}</div>
          </div>
          <!-- 分支节点：条件 / 并行 / 包容 / 路由 -->
          <div v-else class="branch-block">
            <div class="branch-head" :class="{ selected: isSelectedStep(step) }" @click="selectStep(step)">
              <div class="node-head">
                <span class="node-icon" :style="{ '--node-color': KIND_META[step.kind].color }"><component :is="KIND_META[step.kind].icon" aria-hidden="true" /></span>
                <FlowNodeActions v-if="!readOnly" can-move :first="i === 0" :last="i === flow.steps.length - 1" copy-label="复制该分支" @move="moveNode(flow.steps, i, $event)" @copy="copyStep(i)" @remove="deleteNode(flow.steps, i)" />
              </div>
              <button type="button" class="node-title" :aria-pressed="isSelectedStep(step)" @click.stop="selectStep(step)">{{ step.name }}</button>
              <div class="node-badges"><el-tag size="small">{{ KIND_META[step.kind].label }}</el-tag></div>
              <div class="node-sub">{{ branchStepSub(step) }}</div>
            </div>
            <div class="branch-cols">
              <div v-for="(branch, bi) in step.branches" :key="branch.id" class="branch-col" :class="{ selected: isSelectedBranch(step, branch) }">
                <div class="branch-col-head" @click="selectBranch(step, branch)">
                  <div class="branch-col-top">
                    <span class="branch-index" aria-hidden="true">{{ bi + 1 }}</span>
                    <button type="button" class="node-title branch-name" :aria-pressed="isSelectedBranch(step, branch)" @click.stop="selectBranch(step, branch)">{{ branch.name }}</button>
                    <FlowNodeActions v-if="!readOnly" copy-label="复制分支" delete-label="删除分支" :delete-disabled="step.branches.length <= 1" @copy="copyBranch(step, bi)" @remove="deleteBranch(step, bi)" />
                  </div>
                  <div class="branch-cond">{{ branchConditionText(step, branch) }}</div>
                </div>
                <div class="branch-chain">
                  <FlowInsertControl v-bind="insertControlProps(branch.nodes, 0)" @toggle="togglePlus(branch.nodes, 0)" @insert="insertStep(branch.nodes, 0, $event)" />
                  <template v-for="(n, j) in branch.nodes" :key="n.id">
                    <div class="flow-node small" :class="{ selected: isSelectedBranchNode(step, branch, n) }" :draggable="!readOnly"
                      @click="selectBranchNode(step, branch, n)" @dragstart="onDragStart(branch.nodes, j, $event)" @dragover.prevent @drop="onDrop(branch.nodes, j)" @dragend="dragState = null">
                      <div class="node-head">
                        <span class="node-icon" :style="{ '--node-color': KIND_META[n.kind].color }"><component :is="KIND_META[n.kind].icon" aria-hidden="true" /></span>
                        <FlowNodeActions v-if="!readOnly" can-move :first="j === 0" :last="j === branch.nodes.length - 1" @move="moveNode(branch.nodes, j, $event)" @remove="deleteNode(branch.nodes, j)" />
                      </div>
                      <button type="button" class="node-title" :aria-pressed="isSelectedBranchNode(step, branch, n)" @click.stop="selectBranchNode(step, branch, n)">{{ n.name }}</button>
                      <div class="node-badges"><el-tag size="small">{{ KIND_META[n.kind].label }}</el-tag></div>
                      <div class="node-sub">{{ nodeSub(n) }}</div>
                    </div>
                    <FlowInsertControl v-bind="insertControlProps(branch.nodes, j + 1)" @toggle="togglePlus(branch.nodes, j + 1)" @insert="insertStep(branch.nodes, j + 1, $event)" />
                  </template>
                </div>
              </div>
            </div>
          </div>
          <FlowInsertControl v-bind="insertControlProps(flow.steps, i + 1)" @toggle="togglePlus(flow.steps, i + 1)" @insert="insertStep(flow.steps, i + 1, $event)" />
        </template>
        <!-- 结束节点 -->
        <div class="flow-node end-node">
          <div class="node-head">
            <span class="node-icon" style="--node-color:#536471"><CircleCheck aria-hidden="true" /></span>
          </div>
          <div class="node-title">结束</div>
          <div class="node-sub">流程完成</div>
        </div>
          </div>
        </div>
      </section>

      <aside class="panel" aria-labelledby="flow-settings-title">
        <header class="panel-header">
          <h3 id="flow-settings-title" ref="settingsHeading" tabindex="-1">节点设置</h3>
          <div class="flow-actions">
            <span class="panel-mode">{{ readOnly ? '只读' : '配置' }}</span>
            <button v-if="sel" type="button" class="canvas-tool flow-settings-link" @click="showFlowSettings">流程设置</button>
            <button type="button" class="canvas-tool jump-to-canvas" @click="focusCanvas">返回画布</button>
          </div>
        </header>
        <div v-if="!sel">
          <div class="panel-section flow-settings-section">
            <button ref="flowSettingsButton" type="button" class="section-head" :aria-expanded="openSection === 'flowSettings'" aria-controls="flow-settings-rules" @click="toggleSection('flowSettings')">
              <span>流程设置</span>
              <span class="section-chevron" aria-hidden="true">{{ openSection === 'flowSettings' ? '▾' : '▸' }}</span>
            </button>
            <div v-show="openSection === 'flowSettings'" id="flow-settings-rules" class="flow-settings-body" role="group" aria-labelledby="approval-rules-title">
              <h4 id="approval-rules-title">自动审批规则</h4>
              <p class="rule-intro">适用于整个流程，发布后对新申请生效。</p>
              <label v-for="rule in AUTO_APPROVAL_RULES" :key="rule.key" class="approval-rule">
                <input v-model="flow.autoApproval[rule.key]" type="checkbox" :disabled="readOnly" :aria-labelledby="`rule-title-${rule.key}`" :aria-describedby="`rule-help-${rule.key}`" @change="markDirty" />
                <span class="rule-copy">
                  <strong :id="`rule-title-${rule.key}`">{{ rule.title }}</strong>
                  <span :id="`rule-help-${rule.key}`" class="rule-help">{{ rule.help }}</span>
                </span>
              </label>
              <div v-if="isOvertimeFlow" style="margin-top: 14px">
                <h4>加班转换方式</h4>
                <p class="rule-intro">加班审批通过后，加班小时如何转换；跟随考勤组策略时按该员工所属考勤组的策略执行。</p>
                <el-select v-model="flow.overtimeConvertMode" :disabled="readOnly" style="width: 100%" @change="markDirty">
                  <el-option v-for="o in OVERTIME_CONVERT_MODE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                </el-select>
              </div>
            </div>
          </div>
          <p class="panel-hint">{{ readOnly ? '选择画布上的节点，查看该节点的配置。' : '选择画布上的节点，编辑该节点的配置。' }}</p>
        </div>
        <div v-else-if="sel.target === 'initiator'">
          <h3>发起人</h3>
          <el-form label-position="top">
            <div class="panel-section">
              <button type="button" class="section-head" @click="toggleSection('initiator')">
                <span>发起设置</span>
                <span class="section-chevron">{{ openSection === 'initiator' ? '▾' : '▸' }}</span>
              </button>
              <div v-show="openSection === 'initiator'" class="section-body">
                <el-form-item label="谁可以提交">
                  <el-select v-model="flow.initiatorConfig.submitScope" style="width: 100%" @change="markDirty">
                    <el-option value="ALL" label="全部成员" />
                    <el-option value="ROLE" label="指定角色" />
                    <el-option value="USER" label="指定成员" />
                  </el-select>
                </el-form-item>
                <el-form-item v-if="flow.initiatorConfig.submitScope === 'ROLE'" label="指定角色">
                  <el-select v-model="flow.initiatorConfig.submitRoles" multiple style="width: 100%" @change="markDirty">
                    <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                  </el-select>
                </el-form-item>
                <el-form-item v-if="flow.initiatorConfig.submitScope === 'USER'" label="指定成员">
                  <el-select v-model="flow.initiatorConfig.submitUserIds" multiple filterable style="width: 100%" @change="markDirty">
                    <el-option v-for="u in users" :key="u.id" :value="u.id" :label="userLabel(u)" />
                  </el-select>
                </el-form-item>
              </div>
            </div>
            <div class="panel-section">
              <button type="button" class="section-head" @click="toggleSection('initiatorFields')">
                <span>设置字段权限</span>
                <span class="section-chevron">{{ openSection === 'initiatorFields' ? '▾' : '▸' }}</span>
              </button>
              <div v-show="openSection === 'initiatorFields'" class="section-body">
                <p class="muted">发起人在提交表单上各字段的权限，未配置的字段默认可编辑。</p>
                <div v-for="(fp, i) in flow.initiatorConfig.fieldPermissions" :key="i" class="fp-row">
                  <el-select v-model="fp.field" placeholder="字段" style="flex: 1" @change="markDirty">
                    <el-option v-for="o in FIELD_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                  </el-select>
                  <el-select v-model="fp.permission" style="width: 104px" @change="markDirty">
                    <el-option value="EDIT" label="可编辑" />
                    <el-option value="VIEW" label="仅查看" />
                    <el-option value="HIDDEN" label="隐藏" />
                  </el-select>
                  <el-button size="small" @click="removeFieldPerm(flow.initiatorConfig.fieldPermissions, i)">✕</el-button>
                </div>
                <el-button size="small" @click="addFieldPerm(flow.initiatorConfig.fieldPermissions)">+ 添加字段权限</el-button>
              </div>
            </div>
          </el-form>
        </div>
        <div v-else-if="sel.target === 'step' && isBranch(sel.step)">
          <h3>{{ KIND_META[sel.step.kind].label }}设置</h3>
          <el-form label-position="top">
            <el-form-item label="分支名称">
              <el-input v-model="sel.step.name" @input="markDirty" />
            </el-form-item>
          </el-form>
          <p class="muted">{{ branchStepSub(sel.step) }}</p>
          <p class="muted">点下方各分支的标题栏，可设置分支条件（路由分支还可设置跳转目标）；点分支内的“+”添加节点（分支内不支持嵌套分支和子流程）。</p>
        </div>
        <div v-else-if="sel.target === 'branch'">
          <h3>分支设置</h3>
          <el-form label-position="top">
            <div class="panel-section">
              <button type="button" class="section-head" @click="toggleSection('basic')">
                <span>基本信息</span>
                <span class="section-chevron">{{ openSection === 'basic' ? '▾' : '▸' }}</span>
              </button>
              <div v-show="openSection === 'basic'" class="section-body">
                <el-form-item label="分支名称">
                  <el-input v-model="sel.branch.name" @input="markDirty" />
                </el-form-item>
                <el-form-item v-if="sel.step.kind === 'ROUTE'" label="命中时跳转到（其后的审批/办理节点）">
                  <el-select v-model="sel.branch.targetStepId" placeholder="选择目标节点" style="width: 100%" @change="markDirty">
                    <el-option v-for="o in routeTargetOptions(sel.step)" :key="o.value" :value="o.value" :label="o.label" />
                  </el-select>
                  <span class="muted">不命中则按默认边继续正常流程。</span>
                </el-form-item>
              </div>
            </div>
            <template v-if="['CONDITION', 'INCLUSIVE', 'ROUTE'].includes(sel.step.kind)">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('conditions')">
                  <span>条件设置</span>
                  <span class="section-chevron">{{ openSection === 'conditions' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'conditions'" class="section-body">
                  <div class="cond-title">条件（组内条件为“且”，组间为“或”；无条件 = 其他情况）。条件组可嵌套：组内可再加子组，子组与组内条件同为“且”。</div>
                  <template v-for="(row, ri) in condRows(sel.branch.groups, 0, sel.branch.groups)" :key="ri">
                    <div v-if="row.type === 'group'" class="cond-group-head" :style="{ marginLeft: row.depth * 14 + 'px' }">
                      <span class="cond-group-tag">且</span>
                      <span style="flex: 1" />
                      <el-button size="small" @click="addConditionToGroup(row.group)">+ 条件</el-button>
                      <el-button size="small" @click="addSubGroup(row.group)">+ 子组</el-button>
                      <el-button size="small" type="danger" plain @click="removeGroupRow(row)">删除组</el-button>
                    </div>
                    <div v-else class="cond-row" :style="{ marginLeft: row.depth * 14 + 'px' }">
                      <el-select v-model="row.cond.field" style="width: 128px" @change="onConditionFieldChange(row.cond)">
                        <el-option v-for="f in conditionFieldOptions" :key="f.value" :value="f.value" :label="f.label" />
                      </el-select>
                      <el-select v-model="row.cond.op" style="width: 118px" @change="markDirty">
                        <el-option v-for="o in OPS_ALL" :key="o.value" :value="o.value" :label="o.label" />
                      </el-select>
                      <el-select v-if="row.cond.field === 'subType' && !['hasValue', 'noValue'].includes(row.cond.op)" v-model="row.cond.value" placeholder="选择类型" style="flex: 1" @change="markDirty">
                        <el-option v-for="o in subTypeOptionsFor" :key="o.value" :value="o.value" :label="o.label" />
                      </el-select>
                      <el-input v-else-if="!['hasValue', 'noValue'].includes(row.cond.op)" v-model="row.cond.value" :placeholder="['in', 'notIn'].includes(row.cond.op) ? '多个值用英文逗号分隔' : (isNumericField(row.cond.field) ? '数值，如 3' : '值，如 技术部')" style="flex: 1" @input="markDirty" />
                      <span v-else class="muted" style="flex: 1">（无需填值）</span>
                      <el-button size="small" @click="removeCondition(row.group, row.ci)">✕</el-button>
                    </div>
                  </template>
                  <el-button size="small" @click="addGroupTo(sel.branch.groups)">+ 添加条件组（或）</el-button>
                </div>
              </div>
            </template>
            <p v-if="sel.step.kind === 'PARALLEL'" class="muted">并行分支：全部分支同时执行，全部完成后继续。</p>
            <p v-if="sel.step.kind === 'INCLUSIVE'" class="muted">包容分支：条件命中的分支同时执行，全部完成后继续；无条件的分支始终执行。</p>
          </el-form>
        </div>
        <div v-else-if="panelNode">
          <h3>{{ KIND_META[panelNode.kind].label }}设置</h3>
          <el-form label-position="top">
            <div class="panel-section">
              <button type="button" class="section-head" @click="toggleSection('basic')">
                <span>基本信息</span>
                <span class="section-chevron">{{ openSection === 'basic' ? '▾' : '▸' }}</span>
              </button>
              <div v-show="openSection === 'basic'" class="section-body">
                <el-form-item label="节点名称">
                  <el-input v-model="panelNode.name" @input="markDirty" />
                </el-form-item>
              </div>
            </div>
            <template v-if="panelNode.kind === 'APPROVER' || panelNode.kind === 'HANDLER'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('approver')">
                  <span>审批人设置</span>
                  <span class="section-chevron">{{ openSection === 'approver' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'approver'" class="section-body">
                  <el-form-item label="审批人类型">
                    <el-select v-model="panelNode.ruleType" style="width: 100%" @change="onRuleTypeChange(panelNode)">
                      <el-option v-for="o in RULE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="panelNode.ruleType === 'ROLE'" label="角色">
                    <el-select v-model="panelNode.role" style="width: 100%" @change="markDirty">
                      <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="['SPECIFIC_USER', 'ANY_ONE', 'ALL'].includes(panelNode.ruleType)" :label="panelNode.ruleType === 'SPECIFIC_USER' ? '指定成员' : '人员列表'">
                    <el-select v-model="panelNode.userIds" multiple filterable style="width: 100%" @change="markDirty">
                      <el-option v-for="u in users" :key="u.id" :value="u.id" :label="userLabel(u)" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="panelNode.ruleType === 'MULTI_LEVEL_MANAGER'" label="主管级数（1-20）">
                    <el-input-number v-model="panelNode.deptLevel" :min="1" :max="20" @change="markDirty" />
                    <el-checkbox v-model="panelNode.deptLevelSkipSame" @change="markDirty" style="margin-left: 12px">跳过同级主管</el-checkbox>
                  </el-form-item>
                  <el-form-item v-if="panelNode.ruleType === 'FROM_VARIABLE'" label="流程变量名">
                    <el-input v-model="panelNode.variableName" placeholder="如 nextApprover" @input="markDirty" />
                  </el-form-item>
                  <el-form-item v-if="panelNode.ruleType === 'FORM_FIELD'" label="表单内成员字段">
                    <el-input v-model="panelNode.formField" placeholder="如 applicantLeader" @input="markDirty" />
                  </el-form-item>
                  <p v-if="panelNode.ruleType === 'DEPT_MANAGER'" class="muted">申请人所在部门的负责人。</p>
                  <p v-if="panelNode.ruleType === 'DIRECT_MANAGER'" class="muted">申请人的直属主管；发起人是主管本人时自动跳过，无人时自动跳过。</p>
                  <p v-if="panelNode.ruleType === 'DEPT_CONTACT'" class="muted">指定部门的接口人；本系统无接口人字段时回退为部门负责人。</p>
                  <p v-if="panelNode.ruleType === 'SELF'" class="muted">发起人本人审批。</p>
                  <p v-if="panelNode.ruleType === 'SELF_SELECT'" class="muted">提交申请时由发起人选择办理人。</p>
                  <p v-if="panelNode.ruleType === 'THIRD_PARTY'" class="muted">第三方服务审批人：未接入第三方服务，运行时跳过并记日志。</p>
                </div>
              </div>
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('mode')">
                  <span>审批方式与规则</span>
                  <span class="section-chevron">{{ openSection === 'mode' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'mode'" class="section-body">
                  <el-form-item label="多人审批方式">
                    <el-radio-group v-model="panelNode.multiMode" @change="markDirty">
                      <el-radio-button label="ANY">或签（任一人通过）</el-radio-button>
                      <el-radio-button label="ALL">会签（全部通过）</el-radio-button>
                      <el-radio-button label="RATIO">按比例通过</el-radio-button>
                      <el-radio-button label="COUNT">指定人数通过</el-radio-button>
                      <el-radio-button v-if="panelNode.kind === 'HANDLER'" label="SEQUENTIAL">依次审批</el-radio-button>
                    </el-radio-group>
                  </el-form-item>
                  <el-form-item v-if="panelNode.multiMode === 'RATIO'" label="通过比例（1-100）">
                    <el-input-number v-model="panelNode.ratioValue" :min="1" :max="100" @change="markDirty" />
                    <span class="muted">%</span>
                  </el-form-item>
                  <el-form-item v-if="panelNode.multiMode === 'COUNT'" label="通过人数（≥1）">
                    <el-input-number v-model="panelNode.countValue" :min="1" @change="markDirty" />
                    <span class="muted">人</span>
                  </el-form-item>
                  <el-form-item v-if="panelNode.kind === 'APPROVER'" label="审批方式">
                    <el-radio-group v-model="panelNode.approvalType" @change="markDirty">
                      <el-radio-button label="MANUAL">人工审批</el-radio-button>
                      <el-radio-button label="AUTO_PASS">自动通过</el-radio-button>
                      <el-radio-button label="AUTO_REJECT">自动拒绝</el-radio-button>
                    </el-radio-group>
                    <span class="muted">自动通过/拒绝常与条件分支搭配使用。</span>
                  </el-form-item>
                  <el-form-item label="办理人为空时">
                    <el-select v-model="panelNode.emptyHandler" style="width: 100%" @change="markDirty">
                      <el-option value="SKIP" label="跳过该节点" />
                      <el-option value="TO_ADMIN" label="转交管理员" />
                    </el-select>
                  </el-form-item>
                  <el-form-item>
                    <el-checkbox v-model="panelNode.allowEmptySubmit" @change="markDirty">审批人为空时允许提交</el-checkbox>
                  </el-form-item>
                  <p v-if="panelNode.kind === 'HANDLER'" class="muted">办理人节点：办理人提交业务动作后流程继续，没有通过/驳回；“依次审批”按人员顺序一人办完再下一人。</p>
                </div>
              </div>
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('condMode')">
                  <span>条件模式</span>
                  <span class="section-chevron">{{ openSection === 'condMode' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'condMode'" class="section-body">
                  <el-form-item label="条件模式">
                    <el-select v-model="panelNode.conditionMode" style="width: 100%" @change="markDirty">
                      <el-option value="FIXED" label="固定模式（审批人固定）" />
                      <el-option value="CONDITION" label="条件模式（满足条件时用条件审批人）" />
                      <el-option value="MULTI_CONDITION" label="多条件模式（多个条件自上而下，第一个满足的生效）" />
                    </el-select>
                  </el-form-item>
                  <template v-if="panelNode.conditionMode !== 'FIXED'">
                    <div v-for="(ca, cai) in panelNode.conditionApprovers" :key="cai" class="cond-approver">
                      <div class="row cond-approver-head">
                        <strong>条件 {{ cai + 1 }}</strong>
                        <span style="flex: 1" />
                        <el-button size="small" type="danger" plain @click="removeConditionApprover(panelNode, cai)">删除</el-button>
                      </div>
                      <div class="cond-title">满足以下任一组条件时使用该审批人（组内为“且”，组间为“或”）</div>
                      <template v-for="(row, ri) in condRows(ca.groups, 0, ca.groups)" :key="ri">
                        <div v-if="row.type === 'group'" class="cond-group-head" :style="{ marginLeft: row.depth * 14 + 'px' }">
                          <span class="cond-group-tag">且</span>
                          <span style="flex: 1" />
                          <el-button size="small" @click="addConditionToGroup(row.group)">+ 条件</el-button>
                          <el-button size="small" @click="addSubGroup(row.group)">+ 子组</el-button>
                          <el-button size="small" type="danger" plain @click="removeGroupRow(row)">删除组</el-button>
                        </div>
                        <div v-else class="cond-row" :style="{ marginLeft: row.depth * 14 + 'px' }">
                          <el-select v-model="row.cond.field" style="width: 128px" @change="onConditionFieldChange(row.cond)">
                            <el-option v-for="f in conditionFieldOptions" :key="f.value" :value="f.value" :label="f.label" />
                          </el-select>
                          <el-select v-model="row.cond.op" style="width: 118px" @change="markDirty">
                            <el-option v-for="o in OPS_ALL" :key="o.value" :value="o.value" :label="o.label" />
                          </el-select>
                          <el-select v-if="row.cond.field === 'subType' && !['hasValue', 'noValue'].includes(row.cond.op)" v-model="row.cond.value" placeholder="选择类型" style="flex: 1" @change="markDirty">
                            <el-option v-for="o in subTypeOptionsFor" :key="o.value" :value="o.value" :label="o.label" />
                          </el-select>
                          <el-input v-else-if="!['hasValue', 'noValue'].includes(row.cond.op)" v-model="row.cond.value" :placeholder="['in', 'notIn'].includes(row.cond.op) ? '多个值用英文逗号分隔' : (isNumericField(row.cond.field) ? '数值，如 3' : '值，如 技术部')" style="flex: 1" @input="markDirty" />
                          <span v-else class="muted" style="flex: 1">（无需填值）</span>
                          <el-button size="small" @click="removeCondition(row.group, row.ci)">✕</el-button>
                        </div>
                      </template>
                      <el-button size="small" @click="addGroupTo(ca.groups)">+ 添加条件组（或）</el-button>
                      <el-form-item label="条件审批人类型" style="margin-top: 12px">
                        <el-select v-model="ca.step.ruleType" style="width: 100%" @change="markDirty">
                          <el-option v-for="o in RULE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                        </el-select>
                      </el-form-item>
                      <el-form-item v-if="ca.step.ruleType === 'ROLE'" label="角色">
                        <el-select v-model="ca.step.role" style="width: 100%" @change="markDirty">
                          <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                        </el-select>
                      </el-form-item>
                      <el-form-item v-if="['SPECIFIC_USER', 'ANY_ONE', 'ALL'].includes(ca.step.ruleType)" label="人员列表">
                        <el-select v-model="ca.step.userIds" multiple filterable style="width: 100%" @change="markDirty">
                          <el-option v-for="u in users" :key="u.id" :value="u.id" :label="userLabel(u)" />
                        </el-select>
                      </el-form-item>
                      <el-form-item label="多人审批方式">
                        <el-select v-model="ca.step.multiMode" style="width: 100%" @change="markDirty">
                          <el-option value="ANY" label="或签（任一人通过）" />
                          <el-option value="ALL" label="会签（全部通过）" />
                          <el-option value="RATIO" label="按比例通过" />
                          <el-option value="COUNT" label="指定人数通过" />
                        </el-select>
                      </el-form-item>
                    </div>
                    <el-button size="small" @click="addConditionApprover(panelNode)">+ 添加条件审批人</el-button>
                    <p class="muted">按顺序匹配，第一个满足的生效；都不满足时使用节点默认审批人。</p>
                  </template>
                </div>
              </div>
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('fields')">
                  <span>设置字段权限</span>
                  <span class="section-chevron">{{ openSection === 'fields' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'fields'" class="section-body">
                  <p class="muted">该节点办理时申请表单各字段的权限，未配置的字段默认可编辑。</p>
                  <div v-for="(fp, i) in panelNode.fieldPermissions" :key="i" class="fp-row">
                    <el-select v-model="fp.field" placeholder="字段" style="flex: 1" @change="markDirty">
                      <el-option v-for="o in FIELD_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                    </el-select>
                    <el-select v-model="fp.permission" style="width: 104px" @change="markDirty">
                      <el-option value="EDIT" label="可编辑" />
                      <el-option value="VIEW" label="仅查看" />
                      <el-option value="HIDDEN" label="隐藏" />
                    </el-select>
                    <el-button size="small" @click="removeFieldPerm(panelNode.fieldPermissions, i)">✕</el-button>
                  </div>
                  <el-button size="small" @click="addFieldPerm(panelNode.fieldPermissions)">+ 添加字段权限</el-button>
                </div>
              </div>
              <template v-if="panelNode.kind === 'APPROVER'">
                <div class="panel-section">
                  <button type="button" class="section-head" @click="toggleSection('buttons')">
                    <span>操作按钮</span>
                    <span class="section-chevron">{{ openSection === 'buttons' ? '▾' : '▸' }}</span>
                  </button>
                  <div v-show="openSection === 'buttons'" class="section-body">
                    <el-form-item><el-checkbox v-model="panelNode.buttons.approveOpinionRequired" @change="markDirty">同意时意见必填</el-checkbox></el-form-item>
                    <el-form-item><el-checkbox v-model="panelNode.buttons.rejectOpinionRequired" @change="markDirty">拒绝时意见必填</el-checkbox></el-form-item>
                    <el-form-item><el-checkbox v-model="panelNode.buttons.allowDraft" @change="markDirty">允许保存草稿</el-checkbox></el-form-item>
                    <el-form-item><el-checkbox v-model="panelNode.buttons.allowTransfer" @change="markDirty">允许转交</el-checkbox></el-form-item>
                    <el-form-item><el-checkbox v-model="panelNode.buttons.allowAddSign" @change="markDirty">允许加签</el-checkbox></el-form-item>
                    <el-form-item v-if="panelNode.buttons.allowAddSign" label="加签人数上限">
                      <el-input-number v-model="panelNode.buttons.addSignCap" :min="1" @change="markDirty" />
                    </el-form-item>
                  </div>
                </div>
                <div class="panel-section">
                  <button type="button" class="section-head" @click="toggleSection('reject')">
                    <span>跳转配置</span>
                    <span class="section-chevron">{{ openSection === 'reject' ? '▾' : '▸' }}</span>
                  </button>
                  <div v-show="openSection === 'reject'" class="section-body">
                    <el-form-item><el-checkbox v-model="panelNode.rejectConfig.allowResubmit" @change="markDirty">驳回后允许发起人重新提交</el-checkbox></el-form-item>
                    <el-form-item label="驳回后回退到（留空 = 驳回即终结）">
                      <el-select v-model="panelNode.rejectConfig.rollbackNodeCode" clearable placeholder="选择回退节点" style="width: 100%" @change="markDirty">
                        <el-option v-for="o in allTaskNodeOptions(panelNode)" :key="o.value" :value="o.value" :label="o.label" />
                      </el-select>
                    </el-form-item>
                  </div>
                </div>
              </template>
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('advanced')">
                  <span>高级设置</span>
                  <span class="section-chevron">{{ openSection === 'advanced' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'advanced'" class="section-body">
                  <el-form-item><el-checkbox v-model="panelNode.advanced.allowTransfer" @change="markDirty">允许转交</el-checkbox></el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.advanced.allowAddSign" @change="markDirty">允许加签</el-checkbox></el-form-item>
                  <el-form-item v-if="panelNode.advanced.allowAddSign" label="加签人数上限">
                    <el-input-number v-model="panelNode.advanced.addSignCap" :min="1" @change="markDirty" />
                  </el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.advanced.allowReturn" @change="markDirty">允许退回</el-checkbox></el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.advanced.allowComment" @change="markDirty">允许评论</el-checkbox></el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.advanced.allowRecall" @change="markDirty">允许发起人收回</el-checkbox></el-form-item>
                  <el-form-item>
                    <el-checkbox v-model="panelNode.advanced.timeout.enabled" @change="markDirty">启用超时处理</el-checkbox>
                  </el-form-item>
                  <template v-if="panelNode.advanced.timeout.enabled">
                    <el-form-item label="超时时长">
                      <el-input-number v-model="panelNode.advanced.timeout.duration" :min="0" style="width: 120px" @change="markDirty" />
                      <el-select v-model="panelNode.advanced.timeout.unit" style="width: 120px; margin-left: 8px" @change="markDirty">
                        <el-option value="WORKDAY" label="工作日" />
                        <el-option value="NATURAL_DAY" label="自然日" />
                        <el-option value="HOUR" label="小时" />
                        <el-option value="MINUTE" label="分钟" />
                      </el-select>
                    </el-form-item>
                    <el-form-item label="超时动作">
                      <el-select v-model="panelNode.advanced.timeout.action" style="width: 100%" @change="markDirty">
                        <el-option value="REMIND" label="提醒" />
                        <el-option value="AUTO_PASS" label="自动通过" />
                        <el-option value="AUTO_REJECT" label="自动驳回" />
                        <el-option value="AUTO_TRANSFER" label="自动转交管理员" />
                        <el-option value="JUMP" label="跳转到指定节点" />
                      </el-select>
                    </el-form-item>
                    <el-form-item v-if="panelNode.advanced.timeout.action === 'REMIND'" label="最多提醒次数（1-10）">
                      <el-input-number v-model="panelNode.advanced.timeout.remindCount" :min="1" :max="10" @change="markDirty" />
                    </el-form-item>
                    <el-form-item v-if="panelNode.advanced.timeout.action === 'REMIND'" label="提醒间隔（分钟）">
                      <el-input-number v-model="panelNode.advanced.timeout.remindIntervalMinutes" :min="1" @change="markDirty" />
                    </el-form-item>
                    <el-form-item v-if="panelNode.advanced.timeout.action === 'JUMP'" label="跳转到节点">
                      <el-select v-model="panelNode.advanced.timeout.jumpNodeCode" clearable placeholder="选择目标节点" style="width: 100%" @change="markDirty">
                        <el-option v-for="o in allTaskNodeOptions(panelNode)" :key="o.value" :value="o.value" :label="o.label" />
                      </el-select>
                    </el-form-item>
                  </template>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'CC'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('cc')">
                  <span>抄送设置</span>
                  <span class="section-chevron">{{ openSection === 'cc' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'cc'" class="section-body">
                  <el-form-item label="抄送人员">
                    <el-select v-model="panelNode.userIds" multiple filterable style="width: 100%" @change="markDirty">
                      <el-option v-for="u in users" :key="u.id" :value="u.id" :label="userLabel(u)" />
                    </el-select>
                  </el-form-item>
                  <el-form-item label="抄送时机">
                    <el-select v-model="panelNode.ccStage" style="width: 100%" @change="markDirty">
                      <el-option value="START" label="流程开始" />
                      <el-option value="NODE" label="节点完成" />
                      <el-option value="END" label="流程结束" />
                    </el-select>
                  </el-form-item>
                  <p class="muted">抄送人在触发时收到通知，无需审批。</p>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'MESSAGE' || panelNode.kind === 'EMAIL'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('notify')">
                  <span>{{ panelNode.kind === 'MESSAGE' ? '消息设置' : '邮件设置' }}</span>
                  <span class="section-chevron">{{ openSection === 'notify' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'notify'" class="section-body">
                  <el-form-item label="收件人类型">
                    <el-select v-model="panelRecipients.recipientsType" style="width: 100%" @change="markDirty">
                      <el-option value="USER" label="指定成员" />
                      <el-option value="ROLE" label="指定角色" />
                      <el-option value="FIELD" label="表单内成员字段" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="panelRecipients.recipientsType === 'USER'" label="收件人">
                    <el-select v-model="panelRecipients.userIds" multiple filterable style="width: 100%" @change="markDirty">
                      <el-option v-for="u in users" :key="u.id" :value="u.id" :label="userLabel(u)" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="panelRecipients.recipientsType === 'ROLE'" label="角色">
                    <el-select v-model="panelRecipients.role" style="width: 100%" @change="markDirty">
                      <el-option v-for="o in ROLE_OPTIONS" :key="o.value" :value="o.value" :label="o.label" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="panelRecipients.recipientsType === 'FIELD'" label="表单字段">
                    <el-input v-model="panelRecipients.field" placeholder="表单内成员字段名" @input="markDirty" />
                  </el-form-item>
                  <el-form-item v-if="panelNode.kind === 'EMAIL'" label="邮件主题">
                    <el-input v-model="panelNode.email.subject" placeholder="邮件主题" @input="markDirty" />
                  </el-form-item>
                  <el-form-item :label="panelNode.kind === 'EMAIL' ? '邮件内容' : '通知内容'">
                    <el-input :model-value="panelNode.kind === 'EMAIL' ? panelNode.email.content : panelNode.message.content" type="textarea" :rows="3" placeholder="支持占位符：${applicantName} ${typeName} ${durationHours}" @input="setNotifyContent" />
                  </el-form-item>
                  <el-form-item v-if="panelNode.kind === 'MESSAGE'" label="触发时机">
                    <el-select v-model="panelNode.message.triggerStage" style="width: 100%" @change="markDirty">
                      <el-option value="NODE" label="到达节点时" />
                      <el-option value="START" label="流程开始" />
                      <el-option value="END" label="流程结束" />
                    </el-select>
                  </el-form-item>
                  <p v-if="panelNode.kind === 'EMAIL'" class="muted">未配置邮件发件服务时只记日志不真实发信。</p>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'CARD'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('card')">
                  <span>卡片设置</span>
                  <span class="section-chevron">{{ openSection === 'card' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'card'" class="section-body">
                  <el-form-item label="卡片动作">
                    <el-select v-model="panelNode.card.action" style="width: 100%" @change="markDirty">
                      <el-option value="SEND" label="发送卡片" />
                      <el-option value="UPDATE" label="更新卡片" />
                    </el-select>
                  </el-form-item>
                  <el-form-item label="群组">
                    <el-input v-model="panelNode.card.group" placeholder="发送卡片的目标群组" @input="markDirty" />
                  </el-form-item>
                  <el-form-item label="卡片标题">
                    <el-input v-model="panelNode.card.title" placeholder="卡片标题" @input="markDirty" />
                  </el-form-item>
                  <el-form-item label="卡片内容">
                    <el-input v-model="panelNode.card.content" type="textarea" :rows="3" placeholder="卡片内容，支持占位符：${applicantName} ${typeName} ${durationHours}" @input="markDirty" />
                  </el-form-item>
                  <el-form-item v-if="panelNode.card.action === 'UPDATE'" label="卡片 ID">
                    <el-input-number v-model="panelNode.card.cardId" :min="1" placeholder="要更新的卡片 ID" @change="markDirty" />
                  </el-form-item>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'DATA'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('data')">
                  <span>数据设置</span>
                  <span class="section-chevron">{{ openSection === 'data' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'data'" class="section-body">
                  <el-form-item label="操作">
                    <el-select v-model="panelNode.data.operation" style="width: 100%" @change="markDirty">
                      <el-option value="CREATE" label="新增数据" />
                      <el-option value="UPDATE" label="更新数据" />
                      <el-option value="GET_ONE" label="获取单条数据" />
                      <el-option value="GET_MANY" label="获取多条数据" />
                      <el-option value="DELETE" label="删除数据" />
                    </el-select>
                  </el-form-item>
                  <el-form-item v-if="['UPDATE', 'DELETE', 'GET_ONE'].includes(panelNode.data.operation)" label="记录 ID">
                    <el-input-number v-model="panelNode.data.recordId" :min="1" @change="markDirty" />
                  </el-form-item>
                  <el-form-item v-if="['CREATE', 'UPDATE'].includes(panelNode.data.operation)" label="字段（值支持 ${变量} 占位符）">
                    <div v-for="([k, v]) in kvEntries(panelNode.data.fields)" :key="k" class="kv-row">
                      <el-input :model-value="k" placeholder="字段名" @change="val => kvRename(panelNode.data.fields, k, val)" style="flex: 1" />
                      <el-input v-model="panelNode.data.fields[k]" placeholder="值" style="flex: 1" @input="markDirty" />
                      <el-button size="small" @click="kvRemove(panelNode.data.fields, k)">✕</el-button>
                    </div>
                    <el-button size="small" @click="kvAdd(panelNode.data.fields)">+ 添加字段</el-button>
                  </el-form-item>
                  <el-form-item v-if="['UPDATE', 'GET_ONE', 'GET_MANY'].includes(panelNode.data.operation)" label="目标变量">
                    <el-input v-model="panelNode.data.targetField" placeholder="写入的流程变量名" @input="markDirty" />
                  </el-form-item>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'SCRIPT'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('script')">
                  <span>脚本设置</span>
                  <span class="section-chevron">{{ openSection === 'script' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'script'" class="section-body">
                  <el-form-item label="脚本">
                    <el-input v-model="panelNode.script.script" type="textarea" :rows="8" placeholder="示例：output.total = input.days * 8" @input="markDirty" />
                    <span class="muted">支持的子集：input / output 对象、赋值、算术、比较、字符串拼接；不支持网络请求、console、window 等。</span>
                  </el-form-item>
                  <el-form-item label="输入变量（英文逗号分隔）">
                    <el-input :model-value="(panelNode.script.inputs || []).join(', ')" placeholder="如 days, hours" @change="v => { panelNode.script.inputs = parseCsv(v); markDirty() }" />
                  </el-form-item>
                  <el-form-item label="输出变量（英文逗号分隔）">
                    <el-input :model-value="(panelNode.script.outputs || []).join(', ')" placeholder="如 total" @change="v => { panelNode.script.outputs = parseCsv(v); markDirty() }" />
                  </el-form-item>
                  <el-form-item>
                    <el-button size="small" @click="testScriptDry">测试运行（本地校验）</el-button>
                    <span class="muted">仅校验脚本非空并提示支持语法，不执行脚本。</span>
                  </el-form-item>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'SUBFLOW'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('subflow')">
                  <span>子流程设置</span>
                  <span class="section-chevron">{{ openSection === 'subflow' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'subflow'" class="section-body">
                  <el-form-item label="目标流程">
                    <el-select v-model="panelNode.subflow.targetFlowCode" placeholder="选择子流程" style="width: 100%" @change="markDirty">
                      <el-option v-for="o in subflowTargetOptions" :key="o.value" :value="o.value" :label="o.label" />
                    </el-select>
                  </el-form-item>
                  <el-form-item label="字段映射（父流程变量 → 子流程变量）">
                    <div v-for="([k, v]) in kvEntries(panelNode.subflow.fieldMapping)" :key="k" class="kv-row">
                      <el-input :model-value="k" placeholder="父流程变量" @change="val => kvRename(panelNode.subflow.fieldMapping, k, val)" style="flex: 1" />
                      <el-input v-model="panelNode.subflow.fieldMapping[k]" placeholder="子流程变量" style="flex: 1" @input="markDirty" />
                      <el-button size="small" @click="kvRemove(panelNode.subflow.fieldMapping, k)">✕</el-button>
                    </div>
                    <el-button size="small" @click="kvAdd(panelNode.subflow.fieldMapping)">+ 添加映射</el-button>
                  </el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.subflow.waitForChild" @change="markDirty">等待子流程办结后再继续父流程</el-checkbox></el-form-item>
                  <el-form-item><el-checkbox v-model="panelNode.subflow.autoSubmit" @change="markDirty">子流程自动提交（关闭则创建为草稿，需人工提交）</el-checkbox></el-form-item>
                  <p class="muted">最多 3 个子流程节点，不支持嵌套子流程（子流程自身不能再含子流程节点）。</p>
                </div>
              </div>
            </template>
            <template v-else-if="panelNode.kind === 'CONNECTOR'">
              <div class="panel-section">
                <button type="button" class="section-head" @click="toggleSection('connector')">
                  <span>连接器设置</span>
                  <span class="section-chevron">{{ openSection === 'connector' ? '▾' : '▸' }}</span>
                </button>
                <div v-show="openSection === 'connector'" class="section-body">
                  <el-form-item label="服务名">
                    <el-input v-model="panelNode.connector.service" placeholder="如 dingtalk / feishu" @input="markDirty" />
                  </el-form-item>
                  <el-form-item label="连接器参数">
                    <div v-for="([k, v]) in kvEntries(panelNode.connector.config)" :key="k" class="kv-row">
                      <el-input :model-value="k" placeholder="参数名" @change="val => kvRename(panelNode.connector.config, k, val)" style="flex: 1" />
                      <el-input v-model="panelNode.connector.config[k]" placeholder="参数值" style="flex: 1" @input="markDirty" />
                      <el-button size="small" @click="kvRemove(panelNode.connector.config, k)">✕</el-button>
                    </div>
                    <el-button size="small" @click="kvAdd(panelNode.connector.config)">+ 添加参数</el-button>
                  </el-form-item>
                  <p class="muted">未接入第三方连接器，保存配置后运行时跳过并记日志。</p>
                </div>
              </div>
            </template>
            <div class="panel-section">
              <button type="button" class="section-head" @click="toggleSection('actions')">
                <span>操作</span>
                <span class="section-chevron">{{ openSection === 'actions' ? '▾' : '▸' }}</span>
              </button>
              <div v-show="openSection === 'actions'" class="section-body">
                <el-form-item>
                  <el-button type="danger" plain @click="deleteSelectedNode">删除该节点</el-button>
                </el-form-item>
              </div>
            </div>
          </el-form>
        </div>
      </aside>
    </div>
  </div>

  <!-- 版本历史 -->
  <el-dialog v-model="versionsVisible" title="版本历史" width="min(760px, calc(100% - 24px))">
    <el-table :data="versions" stripe style="width: 100%">
      <el-table-column label="版本" width="70"><template #default="{ row }">v{{ row.version }}</template></el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.isPublish === 1 ? 'success' : row.isPublish === 9 ? 'info' : 'warning'">{{ row.isPublish === 1 ? '已发布' : row.isPublish === 9 ? '已失效' : '草稿' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="版本状态" width="100">
        <template #default="{ row }">
          <el-tag :type="versionStateType(versionStateOf(row))">{{ VERSION_STATE_LABEL[versionStateOf(row)] }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="updatedAt" label="更新时间" width="170" />
      <el-table-column label="操作">
        <template #default="{ row }">
          <el-button v-if="!readOnly && row.isPublish !== 1" size="small" type="primary" @click="publishVersion(row)">发布</el-button>
          <el-button v-if="!readOnly && row.isPublish === 1" size="small" @click="unpublishVersion(row)">取消发布</el-button>
          <el-button v-if="!readOnly && versionStateOf(row) === 'ENABLED'" size="small" type="warning" @click="disableVersion(row)">停用</el-button>
          <el-button v-if="!readOnly && versionStateOf(row) === 'DISABLED'" size="small" type="success" @click="enableVersion(row)">启用</el-button>
          <el-button v-if="!readOnly && row.isPublish === 0" size="small" type="danger" @click="deleteVersion(row)">删除草稿</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p class="muted">发布新版本后，在途申请继续走旧版本，新申请使用新版本。停用的已发布流程不能再发起新申请，运行中实例不受影响。</p>
  </el-dialog>

  <!-- 流程测试 -->
  <el-dialog v-model="testVisible" title="测试流程" width="min(680px, calc(100% - 24px))">
    <el-form label-width="110px">
      <el-form-item label="天数（days）">
        <el-input-number v-model="testForm.days" :min="0" :precision="1" placeholder="留空用当前用户数据" />
      </el-form-item>
      <el-form-item label="小时数（hours）">
        <el-input-number v-model="testForm.hours" :min="0" :precision="1" placeholder="留空用当前用户数据" />
      </el-form-item>
      <el-form-item label="子类型（subType）">
        <el-select v-model="testForm.subType" clearable placeholder="留空用当前用户数据" style="width: 100%">
          <el-option v-for="o in subTypeOptionsFor" :key="o.value" :value="o.value" :label="o.label" />
        </el-select>
      </el-form-item>
      <el-form-item label="部门（dept）">
        <el-input v-model="testForm.dept" placeholder="留空用当前用户数据" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="testVisible = false">关闭</el-button>
      <el-button type="primary" :loading="testLoading" @click="runTest">运行测试</el-button>
    </template>
    <div v-if="testResult" class="preview-result">
      <p><strong>{{ testResult.flowName }}</strong>
        <el-tag v-if="testResult.versionState" :type="versionStateType(testResult.versionState)" size="small" style="margin-left: 8px">{{ VERSION_STATE_LABEL[testResult.versionState] || testResult.versionState }}</el-tag>
      </p>
      <p v-if="testResult.initiatorFieldPermissions?.length" class="muted">发起人字段权限：{{ testResult.initiatorFieldPermissions.map(fieldPermLabel).join('、') }}</p>
      <div v-for="st in testResult.steps || []" :key="st.id" class="preview-step">
        <div class="preview-line">
          <el-tag size="small">{{ KIND_META[st.kind]?.label || st.kind }}</el-tag>
          <strong>{{ st.name }}</strong>
          <span class="muted">{{ st.ruleText || st.summary || '' }}</span>
        </div>
        <div class="preview-handlers muted">办理人：{{ (st.handlers || []).map(h => h.name).join('、') || '—' }}<span v-if="st.multiMode"> · {{ multiModeLabel(st.multiMode) }}</span><span v-if="st.approvalType"> · {{ approvalTypeLabel(st.approvalType) }}</span></div>
        <div v-if="st.branches?.length" class="preview-branches">
          <div v-for="b in st.branches" :key="b.name" class="preview-branch" :class="{ matched: b.matched }">
            <div class="preview-branch-head"><strong>{{ b.name }}</strong><el-tag v-if="b.matched" type="success" size="small">命中</el-tag><el-tag v-else type="info" size="small">不命中</el-tag></div>
            <div v-for="n in b.nodes || []" :key="n.id" class="preview-step sub">
              <div class="preview-line">
                <el-tag size="small">{{ KIND_META[n.kind]?.label || n.kind }}</el-tag>
                <strong>{{ n.name }}</strong>
                <span class="muted">{{ n.ruleText || n.summary || '' }}</span>
              </div>
              <div class="preview-handlers muted">办理人：{{ (n.handlers || []).map(h => h.name).join('、') || '—' }}</div>
            </div>
          </div>
        </div>
      </div>
      <p v-if="!(testResult.steps || []).length" class="muted">该流程暂无步骤。</p>
    </div>
  </el-dialog>
</template>

<script setup>
import { ref, reactive, computed, nextTick, onMounted, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Aim, Avatar, Bell, ChatDotRound, CircleCheck, Close, Connection, CreditCard, DataLine, DocumentChecked, FullScreen, Guide, Link, Message, Minus, Notebook, Operation, Plus, Promotion, Switch } from '@element-plus/icons-vue'
import FlowInsertControl from '../components/FlowInsertControl.vue'
import FlowNodeActions from '../components/FlowNodeActions.vue'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()
/** 人事只读：可查看流程定义，不能保存/发布/修改（写接口后端也仅管理员可用）。 */
const readOnly = computed(() => !store.isAdmin)
const guardEdit = () => { if (readOnly.value) { ElMessage.warning('人事角色仅可查看，不能修改流程'); return true }; return false }

/** 四类流程（与后端 flowCode 对应）。 */
const FLOW_TYPES = [
  { type: 'LEAVE', label: '请假', flowCode: 'leave-approval', flowName: '请假审批' },
  { type: 'OVERTIME', label: '加班', flowCode: 'overtime-approval', flowName: '加班审批' },
  { type: 'TRIP', label: '出差', flowCode: 'trip-approval', flowName: '出差审批' },
  { type: 'MAKEUP', label: '补卡', flowCode: 'makeup-approval', flowName: '补卡审批' },
]
const KIND_META = {
  APPROVER: { label: '审批人', icon: DocumentChecked, color: '#245cc2' },
  HANDLER: { label: '办理人', icon: Operation, color: '#6b38bd' },
  CC: { label: '抄送人', icon: Promotion, color: '#147956' },
  CONDITION: { label: '条件分支', icon: Guide, color: '#a45c15' },
  PARALLEL: { label: '并行分支', icon: Connection, color: '#087589' },
  INCLUSIVE: { label: '包容分支', icon: Switch, color: '#186886' },
  ROUTE: { label: '路由分支', icon: Aim, color: '#a72b64' },
  MESSAGE: { label: '消息通知', icon: Bell, color: '#096f91' },
  EMAIL: { label: '发送邮件', icon: Message, color: '#5153a8' },
  CARD: { label: '卡片', icon: CreditCard, color: '#a35b16' },
  DATA: { label: '数据节点', icon: DataLine, color: '#0e796f' },
  SCRIPT: { label: '脚本', icon: Notebook, color: '#475569' },
  SUBFLOW: { label: '子流程', icon: ChatDotRound, color: '#7043c0' },
  CONNECTOR: { label: '连接器', icon: Link, color: '#495d73' },
}
const RULE_OPTIONS = [
  { value: 'SPECIFIC_USER', label: '指定成员' },
  { value: 'ROLE', label: '指定角色' },
  { value: 'DEPT_MANAGER', label: '部门主管' },
  { value: 'MULTI_LEVEL_MANAGER', label: '多级主管' },
  { value: 'DIRECT_MANAGER', label: '直属主管' },
  { value: 'DEPT_CONTACT', label: '指定部门接口人' },
  { value: 'SELF', label: '发起人本人' },
  { value: 'SELF_SELECT', label: '发起人自选' },
  { value: 'FORM_FIELD', label: '表单内成员字段' },
  { value: 'FROM_VARIABLE', label: '从流程变量获取' },
  { value: 'THIRD_PARTY', label: '第三方服务' },
  { value: 'ANY_ONE', label: '任意一人' },
  { value: 'ALL', label: '全部人员' },
]
const ROLE_OPTIONS = [
  { value: 'ADMIN', label: '管理员' },
  { value: 'HR', label: '人事' },
  { value: 'DEPT_MANAGER', label: '部门负责人' },
]
/** 申请表单字段（字段权限用）。 */
const FIELD_OPTIONS = [
  { value: 'durationHours', label: '时长' },
  { value: 'reason', label: '事由' },
  { value: 'subType', label: '类型' },
  { value: 'startTime', label: '开始时间' },
  { value: 'endTime', label: '结束时间' },
  { value: 'makeupDate', label: '补卡日期' },
  { value: 'punchTime', label: '补卡时间' },
]
const FIELD_LABEL = Object.fromEntries(FIELD_OPTIONS.map(o => [o.value, o.label]))
const fieldPermLabel = p => `${FIELD_LABEL[p.field] || p.field}：${p.permission === 'EDIT' ? '可编辑' : p.permission === 'VIEW' ? '仅查看' : '隐藏'}`
/** 各流程可用的条件字段（补卡也有逾期天数/小时数，保证四个流程都能加条件分支）。 */
const CONDITION_FIELDS = {
  LEAVE: [
    { value: 'days', label: '请假天数' },
    { value: 'hours', label: '请假小时数' },
    { value: 'subType', label: '请假类型' },
    { value: 'dept', label: '申请人部门' },
  ],
  OVERTIME: [
    { value: 'hours', label: '加班小时数' },
    { value: 'days', label: '加班天数' },
    { value: 'dept', label: '申请人部门' },
  ],
  TRIP: [
    { value: 'days', label: '出差天数' },
    { value: 'hours', label: '出差小时数' },
    { value: 'dept', label: '申请人部门' },
  ],
  MAKEUP: [
    { value: 'days', label: '补卡逾期天数' },
    { value: 'hours', label: '补卡小时数' },
    { value: 'dept', label: '申请人部门' },
  ],
}
const SUB_TYPE_OPTIONS = {
  LEAVE: [
    { value: 'ANNUAL', label: '年假' },
    { value: 'SICK', label: '病假' },
    { value: 'PERSONAL', label: '事假' },
    { value: 'OTHER', label: '其他' },
  ],
  OVERTIME: [
    { value: 'WEEKDAY', label: '工作日加班' },
    { value: 'WEEKEND', label: '周末加班' },
    { value: 'HOLIDAY', label: '节假日加班' },
  ],
  TRIP: [
    { value: 'LOCAL', label: '市内出差' },
    { value: 'REMOTE', label: '异地出差' },
  ],
  MAKEUP: [
    { value: 'IN', label: '上班卡' },
    { value: 'OUT', label: '下班卡' },
  ],
}
/** 宜搭条件分支 12 种运算符。 */
const OPS_ALL = [
  { value: 'gt', label: '大于' },
  { value: 'ge', label: '大于等于' },
  { value: 'lt', label: '小于' },
  { value: 'le', label: '小于等于' },
  { value: 'eq', label: '等于' },
  { value: 'ne', label: '不等于' },
  { value: 'contains', label: '包含' },
  { value: 'notContains', label: '不包含' },
  { value: 'hasValue', label: '有值' },
  { value: 'noValue', label: '没有值' },
  { value: 'in', label: '等于任意一个' },
  { value: 'notIn', label: '不等于任意一个' },
]
const VERSION_STATE_LABEL = { DESIGN: '设计中', ENABLED: '启用中', DISABLED: '已停用', HISTORY: '历史版本' }
const ZOOM_OPTIONS = [50, 75, 100, 125, 160]
/** 分组“+”菜单：顶层链可加全部；分支内只能加人工/消息/卡片/数据/脚本（不嵌套分支，不含子流程）。 */
const PLUS_GROUPS = [
  { label: '人工节点', items: [
    { kind: 'APPROVER', label: '审批人' },
    { kind: 'HANDLER', label: '执行人' },
    { kind: 'CC', label: '抄送人' },
  ] },
  { label: '消息通知', items: [
    { kind: 'MESSAGE', label: '消息通知' },
    { kind: 'EMAIL', label: '发送邮件' },
  ] },
  { label: '分支节点', items: [
    { kind: 'CONDITION', label: '条件分支' },
    { kind: 'PARALLEL', label: '并行分支' },
    { kind: 'INCLUSIVE', label: '包容分支' },
    { kind: 'ROUTE', label: '路由分支' },
    { kind: 'SUBFLOW', label: '子流程' },
  ] },
  { label: '连接器', items: [{ kind: 'CONNECTOR', label: '连接器' }] },
  { label: '数据服务', items: [
    { kind: 'DATA', label: '新增数据', preset: { operation: 'CREATE' } },
    { kind: 'DATA', label: '更新数据', preset: { operation: 'UPDATE' } },
    { kind: 'DATA', label: '获取单条数据', preset: { operation: 'GET_ONE' } },
    { kind: 'DATA', label: '获取多条数据', preset: { operation: 'GET_MANY' } },
    { kind: 'DATA', label: '删除数据', preset: { operation: 'DELETE' } },
  ] },
  { label: '卡片节点', items: [
    { kind: 'CARD', label: '发送卡片', preset: { action: 'SEND' } },
    { kind: 'CARD', label: '更新卡片', preset: { action: 'UPDATE' } },
  ] },
  { label: '开发者', items: [{ kind: 'SCRIPT', label: '脚本' }] },
]
const BRANCH_ALLOWED_KINDS = ['APPROVER', 'HANDLER', 'CC', 'MESSAGE', 'EMAIL', 'CARD', 'DATA', 'SCRIPT']

const activeType = ref('LEAVE')
const prevType = ref('LEAVE')
const flow = ref(null)
const users = ref([])
const saving = ref(false)
const dirty = ref(false)
/** 选中态：{ target: 'initiator' | 'step' | 'branch' | 'node', step?, branch?, node? } */
const sel = ref(null)
const plusAt = ref(null)
const versionsVisible = ref(false)
const versions = ref([])
/** 右侧面板当前展开的分组（手风琴：一次只展开一个；默认展开当前选中项最相关的分组，其余折叠）。 */
const AUTO_APPROVAL_RULES = [
  { key: 'mergeInitiator', title: '所有发起人合并', help: '发起人同时是审批人时自动通过' },
  { key: 'mergeAdjacent', title: '相邻审批人合并', help: '相邻节点审批人相同时后一节点自动通过' },
  { key: 'dedupe', title: '审批人自动去重', help: '同一审批人已批过后后续节点自动通过' },
]
/** 加班转换方式（仅加班流）：空字符串 = 跟随考勤组策略；随流程保存/发布一起提交，无单独接口。 */
const OVERTIME_CONVERT_MODE_OPTIONS = [
  { value: '', label: '跟随考勤组策略' },
  { value: 'AUTO_COMP_OFF', label: '自动转调休' },
  { value: 'AUTO_WORK_HOURS', label: '自动转工时' },
  { value: 'MANUAL', label: '人工选择' },
]
const isOvertimeFlow = computed(() => flow.value?.type === 'OVERTIME' || activeType.value === 'OVERTIME')
const openSection = ref('flowSettings')
const flowSettingsButton = ref(null)
const toggleSection = id => { openSection.value = openSection.value === id ? null : id }
async function showFlowSettings() {
  sel.value = null
  await nextTick()
  flowSettingsButton.value.focus()
}
function defaultSectionFor(s) {
  if (!s) return 'flowSettings'
  if (s.target === 'initiator') return 'initiator'
  if (s.target === 'branch') return ['CONDITION', 'INCLUSIVE', 'ROUTE'].includes(s.step.kind) ? 'conditions' : 'basic'
  if (s.target === 'step' || s.target === 'node') return 'basic'
  return null
}
watch(sel, s => { openSection.value = defaultSectionFor(s) })

/** 画布缩放 / 全屏 / 拖拽排序。 */
const zoom = ref(100)
const expanded = ref(false)
const expandButton = ref(null)
const canvasViewport = ref(null)
const settingsHeading = ref(null)
const dragState = ref(null)
function changeZoom(direction) {
  zoom.value = ZOOM_OPTIONS[ZOOM_OPTIONS.indexOf(zoom.value) + direction]
}
function backToStart() {
  canvasViewport.value.scrollTo({ top: 0, left: 0 })
}
function focusSettings() {
  settingsHeading.value.focus()
}
function focusCanvas() {
  expandButton.value.focus()
}
async function setExpanded(value) {
  expanded.value = value
  await nextTick()
  expandButton.value.focus({ preventScroll: true })
}
function onWorkspaceEscape(event) {
  if (event.defaultPrevented || event.target.closest('input, textarea, [role="combobox"]')) return
  if (plusAt.value) {
    const trigger = event.target.closest('.plus-row')?.querySelector('.plus-btn')
    plusAt.value = null
    trigger?.focus()
  } else if (expanded.value) {
    setExpanded(false)
  }
}
function onDragStart(list, index, ev) {
  dragState.value = { list, index }
  if (ev.dataTransfer) { ev.dataTransfer.effectAllowed = 'move'; try { ev.dataTransfer.setData('text/plain', String(index)) } catch { /* 忽略 */ } }
}
function onDrop(list, index) {
  if (readOnly.value) { dragState.value = null; return }
  const d = dragState.value
  dragState.value = null
  if (!d || d.list !== list || d.index === index) return
  const [s] = list.splice(d.index, 1)
  list.splice(d.index < index ? index - 1 : index, 0, s)
  markDirty()
}

/** 流程测试对话框。 */
const testVisible = ref(false)
const testLoading = ref(false)
const testResult = ref(null)
const testForm = reactive({ days: null, hours: null, subType: '', dept: '' })
function openTest() {
  if (guardEdit()) return testResult.value = null; testVisible.value = true }
async function runTest() {
  const q = new URLSearchParams()
  if (testForm.days !== null && testForm.days !== '' && testForm.days !== undefined) q.set('days', testForm.days)
  if (testForm.hours !== null && testForm.hours !== '' && testForm.hours !== undefined) q.set('hours', testForm.hours)
  if (testForm.subType) q.set('subType', testForm.subType)
  if (testForm.dept) q.set('dept', testForm.dept)
  const qs = q.toString()
  testLoading.value = true
  try { testResult.value = await api(`/api/flows/${flow.value.flowCode}/preview${qs ? '?' + qs : ''}`) }
  catch (e) { ElMessage.error('预览失败：' + e.message) }
  finally { testLoading.value = false }
}

let seq = 0
const nid = () => 'n' + (++seq) + '_' + Date.now().toString(36)
const markDirty = () => { if (readOnly.value) return; dirty.value = true }

const conditionFieldOptions = computed(() => CONDITION_FIELDS[activeType.value] || [])
const subTypeOptionsFor = computed(() => SUB_TYPE_OPTIONS[activeType.value] || [])
const isNumericField = f => f === 'days' || f === 'hours'
const fieldLabel = f => conditionFieldOptions.value.find(x => x.value === f)?.label || f
const opLabel = o => OPS_ALL.find(x => x.value === o)?.label || o
const roleLabel = r => ROLE_OPTIONS.find(x => x.value === r)?.label || r
const userLabel = u => `${u.displayName || u.username}${u.department ? '（' + u.department + '）' : ''}`
const userNames = ids => (ids || []).map(id => { const u = users.value.find(x => x.id === id); return u ? (u.displayName || u.username) : id }).join('、')
const isBranch = s => ['CONDITION', 'PARALLEL', 'INCLUSIVE', 'ROUTE'].includes(s.kind)
const dataOpLabel = op => ({ CREATE: '新增数据', UPDATE: '更新数据', GET_ONE: '获取单条数据', GET_MANY: '获取多条数据', DELETE: '删除数据' }[op] || op || '未选择操作')
const subflowLabel = code => FLOW_TYPES.find(t => t.flowCode === code)?.flowName || code
const multiModeLabel = m => ({ ANY: '或签', ALL: '会签', RATIO: '按比例通过', COUNT: '指定人数通过', SEQUENTIAL: '依次审批' }[m] || m)
const approvalTypeLabel = a => ({ MANUAL: '人工审批', AUTO_PASS: '自动通过', AUTO_REJECT: '自动拒绝' }[a] || a)
/** 子流程目标：四类流程中除当前流程外。 */
const subflowTargetOptions = computed(() => FLOW_TYPES.filter(t => t.flowCode !== flow.value?.flowCode).map(t => ({ value: t.flowCode, label: t.flowName })))
const parseCsv = v => (v || '').split(',').map(s => s.trim()).filter(Boolean)

/* ---------- 版本状态 ---------- */
function versionStateOf(row) {
  if (row.versionState) return row.versionState
  if (row.isPublish === 1) return row.activityStatus === 0 ? 'DISABLED' : 'ENABLED'
  if (row.isPublish === 9) return 'HISTORY'
  return 'DESIGN'
}
const versionStateType = s => ({ DESIGN: 'warning', ENABLED: 'success', DISABLED: 'danger', HISTORY: 'info' }[s] || 'info')
const flowVersionState = computed(() => {
  if (!flow.value) return 'DESIGN'
  return versionStateOf(flow.value)
})
const initiatorSub = computed(() => {
  const c = flow.value?.initiatorConfig
  if (!c) return '申请人提交（全体员工）'
  if (c.submitScope === 'ROLE') return '申请人提交（角色：' + (c.submitRoles || []).map(roleLabel).join('、') + '）'
  if (c.submitScope === 'USER') return '申请人提交（指定成员：' + (userNames(c.submitUserIds) || '未选择') + '）'
  return '申请人提交（全体员工）'
})

/* ---------- 节点计数（开始 1 + 结束 1 + 每个任务/自动/抄送节点 1 + 条件/路由 1 + 并行/包容 2） ---------- */
function countSteps(steps) {
  let n = 0
  for (const s of steps || []) {
    if (isBranch(s)) {
      n += (s.kind === 'PARALLEL' || s.kind === 'INCLUSIVE') ? 2 : 1
      for (const b of s.branches || []) n += countSteps(b.nodes)
    } else n += 1
  }
  return n
}
const totalNodeCount = computed(() => flow.value ? 2 + countSteps(flow.value.steps) : 0)
const nearNodeLimit = computed(() => totalNodeCount.value > 80 && totalNodeCount.value <= 100)
function countSubflows(steps) {
  let n = 0
  for (const s of steps || []) {
    if (s.kind === 'SUBFLOW') n += 1
    if (s.branches) for (const b of s.branches) n += countSubflows(b.nodes)
  }
  return n
}

/* ---------- 加载 ---------- */
async function loadFlow(type) {
  const t = FLOW_TYPES.find(x => x.type === type)
  try {
    const dto = await api(`/api/flows/${t.flowCode}`)
    let edit = dto
    if (dto.hasDraft && dto.draftDefinitionId) {
      // 已有未发布草稿：直接编辑草稿，避免重复创建新草稿版本
      edit = await api(`/api/flows/by-id/${dto.draftDefinitionId}`)
    }
    normalize(edit)
    flow.value = edit
    dirty.value = false
    sel.value = null
    plusAt.value = null
  } catch (e) { ElMessage.error('加载流程失败：' + e.message) }
}
async function loadUsers() {
  try { users.value = await api('/api/users') } catch (e) { ElMessage.error('加载用户失败：' + e.message) }
}
/** 补客户端 id（后端解析不产生 id）；路由分支按 targetNodeCode 还原 targetStepId；补齐各节点子配置默认值。 */
function normalize(dto) {
  if (!dto.steps) dto.steps = []
  if (!dto.initiatorConfig) dto.initiatorConfig = { submitScope: 'ALL', submitRoles: [], submitUserIds: [], fieldPermissions: [] }
  if (!dto.initiatorConfig.fieldPermissions) dto.initiatorConfig.fieldPermissions = []
  if (!dto.initiatorConfig.submitRoles) dto.initiatorConfig.submitRoles = []
  if (!dto.initiatorConfig.submitUserIds) dto.initiatorConfig.submitUserIds = []
  if (!dto.autoApproval) dto.autoApproval = { mergeInitiator: false, mergeAdjacent: false, dedupe: false }
  if (dto.overtimeConvertMode == null) dto.overtimeConvertMode = ''
  const walk = steps => {
    for (const s of steps || []) {
      if (!s.id) s.id = nid()
      ensureStepDefaults(s)
      if (s.branches) for (const b of s.branches) {
        if (!b.id) b.id = nid()
        if (!b.groups) b.groups = []
        if (!b.nodes) b.nodes = []
        normalizeGroups(b.groups)
        walk(b.nodes)
      }
    }
  }
  walk(dto.steps)
  const topSteps = dto.steps
  const resolveRoutes = steps => {
    for (const s of steps || []) {
      if (s.kind === 'ROUTE' && s.branches) {
        for (const b of s.branches) {
          if (!b.targetStepId && b.targetNodeCode) {
            const t = topSteps.find(x => x.nodeCode === b.targetNodeCode)
            if (t) b.targetStepId = t.id
          }
        }
      }
      if (s.branches) for (const b of s.branches) resolveRoutes(b.nodes)
    }
  }
  resolveRoutes(dto.steps)
}
function normalizeGroups(groups) {
  for (const g of groups || []) {
    if (!g.conditions) g.conditions = []
    if (!g.groups) g.groups = []
    normalizeGroups(g.groups)
  }
}
function ensureStepDefaults(s) {
  if (!s.userIds) s.userIds = []
  if (s.kind === 'APPROVER' || s.kind === 'HANDLER') {
    if (!s.conditionApprovers) s.conditionApprovers = []
    if (!s.fieldPermissions) s.fieldPermissions = []
    if (!s.buttons) s.buttons = {}
    if (!s.rejectConfig) s.rejectConfig = {}
    if (!s.advanced) s.advanced = {}
    if (!s.advanced.timeout) s.advanced.timeout = { enabled: false, duration: 3, unit: 'NATURAL_DAY', action: 'REMIND', remindCount: 3, remindIntervalMinutes: 60, jumpNodeCode: '' }
    if (!s.conditionMode) s.conditionMode = 'FIXED'
    if (!s.multiMode) s.multiMode = 'ANY'
    if (!s.approvalType) s.approvalType = 'MANUAL'
    if (!s.emptyHandler) s.emptyHandler = 'SKIP'
    for (const ca of s.conditionApprovers) {
      if (!ca.groups) ca.groups = []
      if (!ca.step) ca.step = { ruleType: 'DEPT_MANAGER', userIds: [], multiMode: 'ANY' }
      if (!ca.step.userIds) ca.step.userIds = []
      if (!ca.step.multiMode) ca.step.multiMode = 'ANY'
      normalizeGroups(ca.groups)
    }
  }
  if (s.kind === 'CC' && !s.ccStage) s.ccStage = 'NODE'
  if (s.kind === 'MESSAGE' && !s.message) s.message = { recipientsType: 'ROLE', role: 'HR', userIds: [], field: '', content: '', triggerStage: 'NODE' }
  if (s.kind === 'EMAIL' && !s.email) s.email = { recipientsType: 'ROLE', role: 'HR', userIds: [], field: '', subject: '', content: '' }
  if (s.kind === 'MESSAGE' && !s.message.userIds) s.message.userIds = []
  if (s.kind === 'EMAIL' && !s.email.userIds) s.email.userIds = []
  if (s.kind === 'CARD' && !s.card) s.card = { group: '', title: '', content: '', action: 'SEND', cardId: null }
  if (s.kind === 'DATA' && !s.data) s.data = { operation: 'CREATE', recordId: null, fields: {}, targetField: '' }
  if (s.kind === 'DATA' && !s.data.fields) s.data.fields = {}
  if (s.kind === 'SCRIPT' && !s.script) s.script = { script: '', inputs: [], outputs: [] }
  if (s.kind === 'SCRIPT') { if (!s.script.inputs) s.script.inputs = []; if (!s.script.outputs) s.script.outputs = [] }
  if (s.kind === 'SUBFLOW' && !s.subflow) s.subflow = { targetFlowCode: '', fieldMapping: {}, waitForChild: true, autoSubmit: true }
  if (s.kind === 'SUBFLOW' && !s.subflow.fieldMapping) s.subflow.fieldMapping = {}
  if (s.kind === 'CONNECTOR' && !s.connector) s.connector = { service: '', config: {} }
  if (s.kind === 'CONNECTOR' && !s.connector.config) s.connector.config = {}
}
async function switchType(type) {
  if (type === prevType.value) return
  if (dirty.value) {
    try { await ElMessageBox.confirm('当前流程有未保存的修改，切换将丢失，确定切换吗？', '未保存的修改', { type: 'warning' }) }
    catch { activeType.value = prevType.value; return }
  }
  prevType.value = type
  activeType.value = type
  await loadFlow(type)
}

/* ---------- 选中 ---------- */
function selectInitiator() { sel.value = { target: 'initiator' }; plusAt.value = null }
function selectStep(step) { sel.value = { target: 'step', step }; plusAt.value = null }
function selectBranch(step, branch) { sel.value = { target: 'branch', step, branch }; plusAt.value = null }
function selectBranchNode(step, branch, node) { sel.value = { target: 'node', step, branch, node }; plusAt.value = null }
const isSelectedStep = step => sel.value && sel.value.target === 'step' && sel.value.step === step
const isSelectedBranch = (step, branch) => sel.value && sel.value.target === 'branch' && sel.value.step === step && sel.value.branch === branch
const isSelectedNode = step => sel.value && sel.value.target === 'step' && sel.value.step === step
const isSelectedBranchNode = (step, branch, node) => sel.value && sel.value.target === 'node' && sel.value.step === step && sel.value.branch === branch && sel.value.node === node
/** 右侧面板正在编辑的审批/办理/抄送/自动节点（顶层步骤或分支内节点）。 */
const panelNode = computed(() => {
  if (!sel.value) return null
  if (sel.value.target === 'step' && !isBranch(sel.value.step)) return sel.value.step
  if (sel.value.target === 'node') return sel.value.node
  return null
})
/** 消息/邮件节点的收件人配置对象（两者字段结构相同，共用一套编辑界面）。 */
const panelRecipients = computed(() => {
  if (!panelNode.value) return null
  if (panelNode.value.kind === 'MESSAGE') return panelNode.value.message
  if (panelNode.value.kind === 'EMAIL') return panelNode.value.email
  return null
})
function setNotifyContent(v) {
  if (!panelNode.value) return
  if (panelNode.value.kind === 'EMAIL') panelNode.value.email.content = v
  else if (panelNode.value.kind === 'MESSAGE') panelNode.value.message.content = v
  markDirty()
}

/* ---------- 展示文本 ---------- */
function recipientText(m) {
  if (!m) return '未设置'
  if (m.recipientsType === 'USER') return '指定成员：' + (userNames(m.userIds) || '未选择')
  if (m.recipientsType === 'ROLE') return '角色：' + roleLabel(m.role)
  if (m.recipientsType === 'FIELD') return '表单字段：' + (m.field || '未填写')
  return '未设置'
}
function ruleText(s) {
  switch (s.ruleType) {
    case 'SPECIFIC_USER': return '指定成员：' + (userNames(s.userIds) || '未选择')
    case 'ROLE': return '角色：' + roleLabel(s.role)
    case 'DEPT_MANAGER': return '本部门负责人'
    case 'MULTI_LEVEL_MANAGER': return '多级主管：' + (s.deptLevel || '?') + ' 级'
    case 'DIRECT_MANAGER': return '直属主管'
    case 'DEPT_CONTACT': return '指定部门接口人'
    case 'SELF': return '发起人本人'
    case 'SELF_SELECT': return '发起人自选'
    case 'FORM_FIELD': return '表单字段：' + (s.formField || '未填写')
    case 'FROM_VARIABLE': return '流程变量：' + (s.variableName || '未填写')
    case 'THIRD_PARTY': return '第三方服务'
    case 'SUPERIOR': return '申请人上级'
    case 'ANY_ONE': return '任意一人：' + (userNames(s.userIds) || '未选择')
    case 'ALL': return '全部人员：' + (userNames(s.userIds) || '未选择')
    default: return ''
  }
}
function nodeSub(s) {
  if (s.kind === 'CC') return '抄送：' + (userNames(s.userIds) || '未选择') + (s.ccStage === 'START' ? ' · 流程开始' : s.ccStage === 'END' ? ' · 流程结束' : '')
  if (s.kind === 'MESSAGE') return '通知：' + recipientText(s.message) + (s.message?.content ? ' · ' + s.message.content.slice(0, 24) : '')
  if (s.kind === 'EMAIL') return '邮件：' + (s.email?.subject || '未填主题') + ' · ' + recipientText(s.email)
  if (s.kind === 'CARD') return (s.card?.action === 'UPDATE' ? '更新卡片' : '发送卡片') + (s.card?.title ? '：' + s.card.title : '')
  if (s.kind === 'DATA') return '数据：' + dataOpLabel(s.data?.operation)
  if (s.kind === 'SCRIPT') return '脚本：' + ((s.script?.script || '').trim() ? '已配置' : '未填写脚本')
  if (s.kind === 'SUBFLOW') return '子流程：' + (subflowLabel(s.subflow?.targetFlowCode) || '未选择目标流程')
  if (s.kind === 'CONNECTOR') return '连接器：' + (s.connector?.service || '未配置服务')
  let t = ruleText(s)
  if (s.kind === 'APPROVER') {
    if (['ROLE', 'ANY_ONE', 'ALL'].includes(s.ruleType)) t += s.multiMode === 'ALL' ? ' · 会签' : s.multiMode === 'RATIO' ? ` · 按比例 ${s.ratioValue || '?'}%` : s.multiMode === 'COUNT' ? ` · ${s.countValue || '?'} 人通过` : ' · 或签'
    if (s.approvalType === 'AUTO_PASS') t += ' · 自动通过'
    if (s.approvalType === 'AUTO_REJECT') t += ' · 自动拒绝'
  }
  if (s.kind === 'HANDLER' && s.multiMode === 'SEQUENTIAL') t += ' · 依次审批'
  if (s.conditionMode && s.conditionMode !== 'FIXED') t += ' · 条件审批人'
  if (s.emptyHandler === 'TO_ADMIN') t += ' · 为空转交管理员'
  return t
}
function branchStepSub(s) {
  switch (s.kind) {
    case 'CONDITION': return '条件分支：按优先级只走一条分支'
    case 'PARALLEL': return '并行分支：全部分支同时执行，全部完成后继续'
    case 'INCLUSIVE': return '包容分支：条件命中的分支同时执行，全部完成后继续'
    case 'ROUTE': return '路由分支：命中条件的分支跳转到指定节点'
    default: return ''
  }
}
function groupText(g) {
  const parts = (g.conditions || []).map(c => {
    if (c.op === 'hasValue') return `${fieldLabel(c.field)}有值`
    if (c.op === 'noValue') return `${fieldLabel(c.field)}没有值`
    const v = c.value === '' || c.value == null ? ((c.values || []).join(',') || '?') : c.value
    return `${fieldLabel(c.field)}${opLabel(c.op)}${v}`
  })
  for (const sub of g.groups || []) parts.push('(' + groupText(sub) + ')')
  return parts.join(' 且 ')
}
function branchConditionText(step, branch) {
  if (step.kind === 'PARALLEL') return '同时执行'
  if (step.kind === 'ROUTE') {
    const t = routeTargetOptions(step).find(o => o.value === branch.targetStepId)
    const cond = (!branch.groups || !branch.groups.length) ? '其他情况' : branch.groups.map(groupText).join(' 或 ')
    return t ? `${cond} → 跳转到「${t.label}」` : cond
  }
  if (!branch.groups || !branch.groups.length) return '其他情况'
  return branch.groups.map(groupText).join(' 或 ')
}
/** 路由目标：本路由步骤之后的顶层审批/办理节点。 */
function routeTargetOptions(routeStep) {
  const idx = (flow.value?.steps || []).indexOf(routeStep)
  return (flow.value?.steps || []).slice(idx + 1)
    .filter(s => s.kind === 'APPROVER' || s.kind === 'HANDLER')
    .map(s => ({ value: s.id, label: s.name }))
}
/** 全部审批/办理节点（回退、超时跳转目标用）。值优先用已发布节点的 nodeCode，新节点用前端 id。 */
function allTaskNodeOptions(excludeNode) {
  const opts = []
  const walk = steps => {
    for (const s of steps || []) {
      if ((s.kind === 'APPROVER' || s.kind === 'HANDLER') && s !== excludeNode) opts.push({ value: s.nodeCode || s.id, label: s.name })
      if (s.branches) for (const b of s.branches) walk(b.nodes)
    }
  }
  walk(flow.value?.steps || [])
  return opts
}

/* ---------- 编辑操作 ---------- */
function newStep(kind, preset = {}) {
  const base = { id: nid(), kind, name: KIND_META[kind].label, userIds: [], branches: null }
  if (kind === 'APPROVER') return { ...base, name: '审批人', ruleType: 'DEPT_MANAGER', role: 'HR', multiMode: 'ANY', approvalType: 'MANUAL', emptyHandler: 'SKIP', allowEmptySubmit: false, conditionMode: 'FIXED', conditionApprovers: [], fieldPermissions: [], buttons: {}, rejectConfig: {}, advanced: { timeout: { enabled: false, duration: 3, unit: 'NATURAL_DAY', action: 'REMIND', remindCount: 3, remindIntervalMinutes: 60, jumpNodeCode: '' } } }
  if (kind === 'HANDLER') return { ...base, name: '办理人', ruleType: 'ROLE', role: 'HR', multiMode: 'ANY', approvalType: 'MANUAL', emptyHandler: 'SKIP', allowEmptySubmit: false, conditionMode: 'FIXED', conditionApprovers: [], fieldPermissions: [], buttons: {}, rejectConfig: {}, advanced: { timeout: { enabled: false, duration: 3, unit: 'NATURAL_DAY', action: 'REMIND', remindCount: 3, remindIntervalMinutes: 60, jumpNodeCode: '' } } }
  if (kind === 'CC') return { ...base, name: '抄送人', ccStage: 'NODE' }
  if (kind === 'MESSAGE') return { ...base, name: '消息通知', message: { recipientsType: 'ROLE', role: 'HR', userIds: [], field: '', content: '', triggerStage: 'NODE' } }
  if (kind === 'EMAIL') return { ...base, name: '发送邮件', email: { recipientsType: 'ROLE', role: 'HR', userIds: [], field: '', subject: '', content: '' } }
  if (kind === 'CARD') return { ...base, name: preset.action === 'UPDATE' ? '更新卡片' : '发送卡片', card: { group: '', title: '', content: '', action: preset.action || 'SEND', cardId: null } }
  if (kind === 'DATA') return { ...base, name: dataOpLabel(preset.operation || 'CREATE'), data: { operation: preset.operation || 'CREATE', recordId: null, fields: {}, targetField: '' } }
  if (kind === 'SCRIPT') return { ...base, name: '脚本', script: { script: '', inputs: [], outputs: [] } }
  if (kind === 'SUBFLOW') return { ...base, name: '子流程', subflow: { targetFlowCode: '', fieldMapping: {}, waitForChild: true, autoSubmit: true } }
  if (kind === 'CONNECTOR') return { ...base, name: '连接器', connector: { service: '', config: {} } }
  const b1 = defaultBranch('分支 1', true)
  const b2 = defaultBranch('其他情况', false)
  if (kind === 'CONDITION') return { ...base, name: '条件分支', branches: [b1, b2] }
  if (kind === 'PARALLEL') return { ...base, name: '并行分支', branches: [defaultBranch('分支 1', false), defaultBranch('分支 2', false)] }
  if (kind === 'INCLUSIVE') return { ...base, name: '包容分支', branches: [b1, b2] }
  if (kind === 'ROUTE') return { ...base, name: '路由分支', branches: [b1, b2] }
  return base
}
function defaultBranch(name, withCondition) {
  return {
    id: nid(), name,
    groups: withCondition ? [newGroup()] : [],
    nodes: [], targetStepId: '',
  }
}
const defaultField = () => (CONDITION_FIELDS[activeType.value] || [])[0]?.value || 'days'
function newGroup() {
  return { conditions: [{ field: defaultField(), op: 'gt', value: '' }], groups: [] }
}
function plusGroupsFor(list) {
  const top = list === flow.value?.steps
  return PLUS_GROUPS.map(g => ({ label: g.label, items: g.items.filter(it => top || BRANCH_ALLOWED_KINDS.includes(it.kind)) })).filter(g => g.items.length)
}
function insertControlProps(list, index) {
  return {
    groups: plusGroupsFor(list), kinds: KIND_META, readonly: readOnly.value,
    open: plusAt.value?.list === list && plusAt.value.index === index,
  }
}
function togglePlus(list, index) {
  if (readOnly.value) return
  if (plusAt.value && plusAt.value.list === list && plusAt.value.index === index) plusAt.value = null
  else plusAt.value = { list, index }
}
function insertStep(list, index, item) {
  if (readOnly.value) return
  const step = newStep(item.kind, item.preset || {})
  list.splice(index, 0, step)
  plusAt.value = null
  if (list === flow.value.steps) { sel.value = { target: 'step', step } }
  else {
    let placed = false
    for (const s of flow.value.steps) {
      if (s.branches) for (const b of s.branches) {
        if (b.nodes === list) { sel.value = { target: 'node', step: s, branch: b, node: step }; placed = true; break }
      }
      if (placed) break
    }
    if (!placed) sel.value = { target: 'step', step }
  }
  markDirty()
}
function moveNode(list, index, dir) {
  if (readOnly.value) return
  const j = index + dir
  if (j < 0 || j >= list.length) return
  const [s] = list.splice(index, 1)
  list.splice(j, 0, s)
  markDirty()
}
async function deleteNode(list, index) {
  if (readOnly.value) return
  try { await ElMessageBox.confirm('确定删除该节点吗？', '删除节点', { type: 'warning' }) } catch { return }
  const [removed] = list.splice(index, 1)
  if (sel.value && (sel.value.step === removed || sel.value.node === removed)) sel.value = null
  markDirty()
}
function copyStep(index) {
  if (readOnly.value) return
  const clone = JSON.parse(JSON.stringify(flow.value.steps[index]))
  reId(clone)
  clone.name = clone.name + '（副本）'
  flow.value.steps.splice(index + 1, 0, clone)
  markDirty()
}
function copyBranch(step, bi) {
  if (readOnly.value) return
  const clone = JSON.parse(JSON.stringify(step.branches[bi]))
  reId(clone)
  clone.name = clone.name + '（副本）'
  step.branches.splice(bi + 1, 0, clone)
  markDirty()
}
async function deleteBranch(step, bi) {
  if (readOnly.value) return
  if (step.branches.length <= 1) return
  try { await ElMessageBox.confirm('确定删除该分支吗？', '删除分支', { type: 'warning' }) } catch { return }
  const [removed] = step.branches.splice(bi, 1)
  if (sel.value && sel.value.branch === removed) sel.value = null
  markDirty()
}
function reId(obj) {
  if (!obj || typeof obj !== 'object') return
  if (obj.id !== undefined) obj.id = nid()
  if (Array.isArray(obj.branches)) for (const b of obj.branches) reId(b)
  if (Array.isArray(obj.nodes)) for (const n of obj.nodes) reId(n)
}
function deleteSelectedNode() {
  if (readOnly.value) return
  if (!panelNode.value) return
  const node = panelNode.value
  const removeFrom = list => {
    const i = list.indexOf(node)
    if (i >= 0) { list.splice(i, 1); return true }
    return false
  }
  if (removeFrom(flow.value.steps)) { sel.value = null; markDirty(); return }
  for (const s of flow.value.steps) {
    if (s.branches) for (const b of s.branches) {
      if (removeFrom(b.nodes)) { sel.value = null; markDirty(); return }
    }
  }
}
function onRuleTypeChange(node) {
  if (node.ruleType === 'SPECIFIC_USER' && node.userIds && node.userIds.length > 1) node.userIds = node.userIds.slice(0, 1)
  markDirty()
}

/* ---------- 条件编辑（扁平化渲染，支持嵌套组） ---------- */
/** 把嵌套条件组展平成渲染行：group 行（组头）+ cond 行（条件），depth 用于缩进。 */
function condRows(groups, depth = 0, parentArr = null) {
  const rows = []
  for (let gi = 0; gi < (groups || []).length; gi++) {
    const g = groups[gi]
    rows.push({ type: 'group', group: g, depth, parentArr, gi })
    for (let ci = 0; ci < (g.conditions || []).length; ci++) {
      rows.push({ type: 'cond', cond: g.conditions[ci], group: g, depth: depth + 1, ci })
    }
    if ((g.groups || []).length) rows.push(...condRows(g.groups, depth + 1, g.groups))
  }
  return rows
}
function hasAnyCondition(groups) {
  for (const g of groups || []) {
    if ((g.conditions || []).length) return true
    if (hasAnyCondition(g.groups)) return true
  }
  return false
}
function addConditionToGroup(group) {
  if (!group.conditions) group.conditions = []
  group.conditions.push({ field: defaultField(), op: 'gt', value: '' })
  markDirty()
}
function removeCondition(group, ci) {
  group.conditions.splice(ci, 1)
  markDirty()
}
function addGroupTo(groups) {
  groups.push(newGroup())
  markDirty()
}
function addSubGroup(group) {
  if (readOnly.value) return
  if (!group.groups) group.groups = []
  group.groups.push(newGroup())
  markDirty()
}
function removeGroupRow(row) {
  if (readOnly.value) return
  if (!row.parentArr) return
  row.parentArr.splice(row.gi, 1)
  markDirty()
}
function onConditionFieldChange(c) {
  c.op = c.field === 'subType' ? 'eq' : 'gt'
  c.value = ''
  c.values = []
  markDirty()
}
function addConditionApprover(node) {
  if (readOnly.value) return
  if (!node.conditionApprovers) node.conditionApprovers = []
  node.conditionApprovers.push({ groups: [newGroup()], step: { ruleType: 'DEPT_MANAGER', role: 'HR', userIds: [], multiMode: 'ANY' } })
  markDirty()
}
function removeConditionApprover(node, i) {
  if (readOnly.value) return
  node.conditionApprovers.splice(i, 1)
  markDirty()
}

/* ---------- 字段权限 / 键值对编辑 ---------- */
function addFieldPerm(list) {
  if (readOnly.value) return
  list.push({ field: 'durationHours', permission: 'EDIT' })
  markDirty()
}
function removeFieldPerm(list, i) {
  if (readOnly.value) return
  list.splice(i, 1)
  markDirty()
}
const kvEntries = obj => obj ? Object.entries(obj) : []
function kvAdd(obj) {
  if (readOnly.value) return
  if (!obj) return
  let k = 'field' + (Object.keys(obj).length + 1)
  while (k in obj) k += '_1'
  obj[k] = ''
  markDirty()
}
function kvRemove(obj, key) {
  if (readOnly.value) return
  delete obj[key]
  markDirty()
}
function kvRename(obj, oldKey, newKey) {
  if (readOnly.value) return
  newKey = (newKey || '').trim()
  if (!newKey || newKey === oldKey) return
  if (newKey in obj) { ElMessage.warning('键名已存在'); return }
  const v = obj[oldKey]
  delete obj[oldKey]
  obj[newKey] = v
  markDirty()
}

/* ---------- 脚本本地 dry check（不执行，不调后端） ---------- */
function testScriptDry() {
  const s = panelNode.value?.script?.script || ''
  if (!s.trim()) { ElMessage.warning('请先填写脚本'); return }
  ElMessageBox.alert(
    '脚本为非空，通过基本检查（仅做本地校验，不执行脚本）。\n\n支持的语法子集：input 对象读输入变量，output 对象写出结果；赋值、算术、比较、字符串拼接。\n不支持网络请求、console、window 等。\n\n脚本由后端安全子集解释器在流程运行时执行。',
    '脚本检查', { confirmButtonText: '知道了' })
}

/* ---------- 保存前校验 ---------- */
function validateFlow() {
  if (totalNodeCount.value > 100) return `节点总数 ${totalNodeCount.value} 超过上限 100，请删除部分节点后再保存`
  if (countSubflows(flow.value.steps) > 3) return '子流程节点最多 3 个'
  const errs = []
  const checkNode = s => {
    const where = `「${s.name || KIND_META[s.kind]?.label || s.kind}」`
    if (s.kind === 'APPROVER' || s.kind === 'HANDLER') {
      if (s.multiMode === 'RATIO' && !(s.ratioValue >= 1 && s.ratioValue <= 100)) errs.push(where + '按比例通过需填写 1-100 的比例')
      if (s.multiMode === 'COUNT' && !(s.countValue >= 1)) errs.push(where + '指定人数通过需填写 ≥1 的人数')
      if (s.ruleType === 'MULTI_LEVEL_MANAGER' && !(s.deptLevel >= 1 && s.deptLevel <= 20)) errs.push(where + '多级主管需填写 1-20 的级数')
      if (s.ruleType === 'FROM_VARIABLE' && !(s.variableName || '').trim()) errs.push(where + '从流程变量获取需填写变量名')
      if (s.ruleType === 'FORM_FIELD' && !(s.formField || '').trim()) errs.push(where + '表单内成员字段需填写字段名')
      if (s.conditionMode === 'CONDITION' || s.conditionMode === 'MULTI_CONDITION') {
        const list = s.conditionApprovers || []
        if (!list.length) errs.push(where + '条件模式需至少配置一个条件审批人')
        list.forEach((ca, i) => { if (!hasAnyCondition(ca.groups)) errs.push(where + `第 ${i + 1} 个条件审批人需至少配置一个条件`) })
      }
    }
    if (s.kind === 'SCRIPT' && !(s.script?.script || '').trim()) errs.push(where + '脚本节点需填写脚本')
    if (s.kind === 'SUBFLOW') {
      if (!s.subflow?.targetFlowCode) errs.push(where + '子流程需选择目标流程')
      else if (s.subflow.targetFlowCode === flow.value.flowCode) errs.push(where + '子流程不能指向自身流程')
    }
    if (s.kind === 'DATA' && !s.data?.operation) errs.push(where + '数据节点需选择操作')
  }
  const walk = steps => { for (const s of steps || []) { checkNode(s); if (s.branches) for (const b of s.branches) walk(b.nodes) } }
  walk(flow.value.steps)
  return errs.length ? errs[0] + (errs.length > 1 ? `（共 ${errs.length} 项问题）` : '') : null
}

/* ---------- 保存 / 发布 / 版本 ---------- */
function fixConds(groups) {
  for (const g of groups || []) {
    for (const c of g.conditions || []) {
      if (c.op === 'in' || c.op === 'notIn') c.values = (c.value || '').split(',').map(x => x.trim()).filter(Boolean)
      if (c.op === 'hasValue' || c.op === 'noValue') { c.value = ''; c.values = [] }
    }
    fixConds(g.groups)
  }
}
function toSaveDto() {
  const dto = JSON.parse(JSON.stringify(flow.value))
  // targetNodeCode 是解析产物，保存时以后端按 targetStepId 重建为准，清空避免 stale 值
  const strip = steps => {
    for (const s of steps || []) {
      if (s.branches) for (const b of s.branches) { b.targetNodeCode = null; fixConds(b.groups); strip(b.nodes) }
      if (s.conditionApprovers) for (const ca of s.conditionApprovers) fixConds(ca.groups)
    }
  }
  strip(dto.steps)
  return dto
}
async function saveDraft() {
  if (guardEdit()) return
  if (!flow.value?.definitionId) { ElMessage.warning('该流程尚未创建，请先在版本历史中确认'); return }
  const err = validateFlow()
  if (err) { ElMessage.error(err); return }
  saving.value = true
  try {
    const saved = await api(`/api/flows/${flow.value.definitionId}`, { method: 'PUT', body: toSaveDto() })
    normalize(saved)
    flow.value = saved
    dirty.value = false
    ElMessage.success('草稿已保存')
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
  finally { saving.value = false }
}
async function publishFlow() {
  if (guardEdit()) return
  if (dirty.value) await saveDraft()
  if (dirty.value) return // 保存失败时不发布
  saving.value = true
  try {
    const saved = await api(`/api/flows/${flow.value.definitionId}/publish`, { method: 'POST' })
    normalize(saved)
    flow.value = saved
    dirty.value = false
    ElMessage.success('已发布新版本，新申请将使用新版本')
  } catch (e) { ElMessage.error('发布失败：' + e.message) }
  finally { saving.value = false }
}
async function openVersions() {
  try {
    versions.value = await api(`/api/flows/${flow.value.flowCode}/versions`)
    versionsVisible.value = true
  } catch (e) { ElMessage.error('加载版本失败：' + e.message) }
}
async function publishVersion(v) {
  if (guardEdit()) return
  try {
    await api(`/api/flows/${v.definitionId}/publish`, { method: 'POST' })
    ElMessage.success('已发布 v' + v.version)
    await openVersions()
    await loadFlow(activeType.value)
  } catch (e) { ElMessage.error('发布失败：' + e.message) }
}
async function unpublishVersion(v) {
  if (guardEdit()) return
  try {
    await api(`/api/flows/${v.definitionId}/unpublish`, { method: 'POST' })
    ElMessage.success('已取消发布')
    await openVersions()
    await loadFlow(activeType.value)
  } catch (e) { ElMessage.error('取消发布失败：' + e.message) }
}
async function disableVersion(v) {
  if (guardEdit()) return
  try {
    await api(`/api/flows/${v.definitionId}/disable`, { method: 'POST' })
    ElMessage.success('已停用 v' + v.version)
    await openVersions()
    await loadFlow(activeType.value)
  } catch (e) { ElMessage.error('停用失败：' + e.message) }
}
async function enableVersion(v) {
  if (guardEdit()) return
  try {
    await api(`/api/flows/${v.definitionId}/enable`, { method: 'POST' })
    ElMessage.success('已启用 v' + v.version)
    await openVersions()
    await loadFlow(activeType.value)
  } catch (e) { ElMessage.error('启用失败：' + e.message) }
}
async function deleteVersion(v) {
  if (guardEdit()) return
  try { await ElMessageBox.confirm(`确定删除草稿 v${v.version} 吗？`, '删除草稿', { type: 'warning' }) } catch { return }
  try {
    await api(`/api/flows/${v.definitionId}`, { method: 'DELETE' })
    ElMessage.success('草稿已删除')
    await openVersions()
    await loadFlow(activeType.value)
  } catch (e) { ElMessage.error('删除失败：' + e.message) }
}

onMounted(async () => {
  await loadUsers()
  await loadFlow(activeType.value)
})
</script>

<style scoped>
/* ---- 页面头部、版本区与设计工作区 ---- */
.flow-page { --flow-border: #dce7e6; --flow-ink: #183734; color: var(--flow-ink); display: grid; gap: 14px; }
.flow-header, .flow-version, .canvas-frame, .panel { min-width: 0; border: 1px solid var(--flow-border); border-radius: 16px; background: #fff; }
.flow-header { padding: 22px 24px 0; background: linear-gradient(125deg, #f0fbf7, #fff 67%); }
.flow-kicker { margin: 0 0 5px; font-size: 12px; font-weight: 700; letter-spacing: .09em; color: var(--accent); }
.flow-header h2 { margin: 0; font-size: clamp(23px, 3vw, 29px); line-height: 1.3; }
.flow-intro { font-size: 13px; color: #526662; line-height: 1.6; margin: 6px 0 12px; }
.flow-tabs :deep(.el-tabs__header) { margin: 0; }
.flow-tabs :deep(.el-tabs__nav-wrap::after) { height: 1px; }
.flow-version { padding: 14px 18px 12px; }
.flow-bar, .flow-version-title, .flow-actions { display: flex; align-items: center; flex-wrap: wrap; }
.flow-bar { justify-content: space-between; gap: 12px; }
.flow-version-title { gap: 7px; }
.flow-version-title h3, .canvas-toolbar h3, .panel-header h3 { margin: 0; font-size: 16px; overflow-wrap: anywhere; }
.flow-version-meta { margin: 4px 0 0; font-size: 12px; color: #526662; }
.flow-actions { gap: 6px; }
.flow-actions :deep(.el-button + .el-button) { margin-left: 0; }
.version-note { border-top: 1px solid #edf2f1; margin: 11px 0 0; padding-top: 9px; color: #526662; font-size: 12px; line-height: 1.6; }
.canvas-toolbar .count-warn { color: #92400e; font-weight: 600; }
.canvas-toolbar .count-over { color: #b91c1c; font-weight: 600; }
.warn-box { background: #fffbeb; border: 1px solid #fde68a; color: #92400e; border-radius: 10px; padding: 10px 14px; font-size: 13px; line-height: 1.6; margin: 0; }
.designer { display: grid; gap: 14px; grid-template-columns: minmax(0, 1fr) minmax(300px, 36%); align-items: start; }
.designer.readonly .panel :is(.el-input, .el-select, .el-checkbox, .el-switch, .el-radio-group, .el-input-number, input, select, textarea) { pointer-events: none; }
.designer.readonly .panel button:not(.section-head, .jump-to-canvas, .flow-settings-link) { pointer-events: none; }
:global(html:has(.designer.is-expanded)) { overflow: hidden; }
:global(body:has(.designer.is-expanded) .sidebar) { visibility: hidden; }
/* 留在页面内，不遮挡 Element Plus 挂载到 body 的下拉菜单和弹窗。 */
.designer.is-expanded { position: fixed; inset: 0; z-index: 1500; padding: clamp(8px, 1.5vw, 20px); background: #e9f1f0; gap: 12px; grid-template-columns: minmax(0, 1fr) minmax(310px, 30%); grid-template-rows: minmax(0, 1fr); align-items: stretch; }
.is-expanded .canvas-frame, .is-expanded .panel { min-height: 0; }
.is-expanded .panel { position: static; max-height: none; }
.canvas-frame { overflow: hidden; display: flex; flex-direction: column; }
.canvas-toolbar, .panel-header { display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 12px 15px; border-bottom: 1px solid var(--flow-border); }
.canvas-toolbar { flex-wrap: wrap; flex: none; }
.canvas-heading, .canvas-tools, .zoom-controls, .canvas-tool { display: flex; align-items: center; }
.canvas-heading { gap: 9px; }
.canvas-heading-icon { width: 34px; height: 34px; font-size: 18px; color: var(--accent); background: var(--accent-soft); border-radius: 9px; }
.canvas-tools { gap: 6px; flex-wrap: wrap; }
.zoom-controls { gap: 3px; border: 1px solid var(--flow-border); border-radius: 8px; }
.zoom-controls output { width: 43px; text-align: center; font-size: 12px; font-variant-numeric: tabular-nums; }
.zoom-controls button, .canvas-tool { height: 31px; border-radius: 7px; background: #fff; color: var(--flow-ink); font: inherit; font-size: 12px; cursor: pointer; }
.zoom-controls button { width: 29px; display: grid; place-items: center; border: 0; padding: 0; }
.canvas-tool { gap: 4px; padding: 0 7px; border: 1px solid var(--flow-border); white-space: nowrap; }
.expand-tool { color: var(--accent); background: var(--accent-soft); }
.canvas-tools button:hover:not(:disabled) { background: #dbefe9; color: var(--accent); }
.canvas-tools button:disabled { opacity: .5; cursor: default; }
.canvas-tools svg { width: 15px; height: 15px; flex: none; }
.canvas-viewport { min-height: 320px; max-height: min(68dvh, 760px); overflow: auto; background: radial-gradient(circle, #c9dfda 1px, transparent 1px) 0 0 / 19px 19px, #f4f9f7; }
.is-expanded .canvas-viewport { min-height: 0; max-height: none; flex: 1; overscroll-behavior: contain; }
.canvas { min-width: 0; padding: 28px clamp(10px, 3vw, 38px) 38px; display: flex; flex-direction: column; align-items: center; }
.canvas-toolbar button:focus-visible, .node-title:focus-visible, .canvas-viewport:focus-visible, .panel-header :focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
.canvas-viewport:focus-visible { outline-offset: -2px; }
.jump-to-settings, .jump-to-canvas { display: none; }
.panel { padding: 14px; position: sticky; top: 16px; max-height: calc(100vh - 32px); overflow-y: auto; }
.panel h3 { margin: 0 0 14px; font-size: 15px; }
.panel-header { margin: -14px -14px 14px; }
.panel-header h3 { margin: 0; }
.panel-mode { border-radius: 999px; background: var(--accent-soft); color: var(--accent); font-size: 12px; padding: 3px 8px; }
.panel-hint { margin: 0 0 10px; font-size: 13px; line-height: 1.65; color: #526662; }
@media (max-width: 1050px) {
  .designer { grid-template-columns: minmax(0, 1fr); }
  .panel { position: static; max-height: none; }
  .designer:not(.is-expanded) :is(.jump-to-settings, .jump-to-canvas) { display: inline-flex; }
}
@media (max-width: 760px) {
  .designer.is-expanded { grid-template-columns: minmax(0, 1fr); grid-template-rows: auto auto; align-content: start; overflow-y: auto; }
  .is-expanded .canvas-viewport { min-height: min(36dvh, 320px); max-height: 53dvh; }
  .is-expanded :is(.jump-to-settings, .jump-to-canvas) { display: inline-flex; }
}
@media (max-width: 520px) {
  .flow-header { padding: 16px 14px 0; }
  .flow-version { padding: 12px 14px; }
  .cond-row, .fp-row, .kv-row { flex-wrap: wrap; }
}
/* ---- 右侧面板折叠分组：默认只展开当前分组 ---- */
.panel-section { border: 1px solid #e5e7eb; border-radius: 12px; margin-bottom: 12px; overflow: hidden; background: #fff; }
.section-head { width: 100%; display: flex; justify-content: space-between; align-items: center; gap: 8px; padding: 14px 16px; background: #f8fafc; border: none; cursor: pointer; font-size: 14px; font-weight: 600; color: #1f2937; }
.section-head:hover { background: #f1f5f9; }
.section-chevron { color: #9ca3af; font-size: 13px; flex-shrink: 0; }
.section-body { padding: 18px 16px 6px; }
.section-body .el-form-item { margin-bottom: 18px; }
.section-body .el-form-item:last-child { margin-bottom: 10px; }
.section-body .muted { margin: 0 0 14px; }
.flow-settings-section { border-color: var(--flow-border); }
.flow-settings-section .section-head { background: #f0f7f5; color: var(--accent); }
.flow-settings-section .section-head:hover { background: var(--accent-soft); }
.flow-settings-section .section-head:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }
.flow-settings-body { display: grid; gap: 8px; padding: 12px; }
.flow-settings-body h4 { margin: 0; font-size: 14px; }
.rule-intro { margin: -4px 0 2px; color: #526662; font-size: 12px; line-height: 1.6; }
.approval-rule { display: grid; grid-template-columns: 16px minmax(0, 1fr); gap: 9px; align-items: start; border: 1px solid var(--flow-border); border-radius: 9px; padding: 9px; cursor: pointer; }
.approval-rule:has(input:checked) { background: #f0f8f5; border-color: #a8ccc5; }
.approval-rule:has(input:focus-visible) { outline: 2px solid var(--accent); outline-offset: 2px; }
.approval-rule:has(input:disabled) { cursor: default; }
.approval-rule input { width: 16px; height: 16px; margin: 2px 0 0; accent-color: var(--accent); cursor: inherit; }
.rule-copy { display: grid; gap: 3px; min-width: 0; overflow-wrap: anywhere; line-height: 1.5; }
.rule-copy strong { font-size: 13px; }
.rule-help { color: #526662; font-size: 12px; }
/* ---- 节点卡片：图标 / 名称 / 徽标 / 摘要纵向分行，留白更大 ---- */
.flow-node { width: min(100%, 310px); min-width: 0; background: #fff; border: 1px solid var(--flow-border); border-radius: 12px; padding: 12px 14px; display: flex; flex-direction: column; cursor: pointer; box-shadow: 0 2px 8px #1837340c; }
.flow-node:hover { border-color: #80b8b1; }
.flow-node.selected { border-color: var(--accent); box-shadow: 0 0 0 3px #0f766e24; }
.flow-node.small { width: 100%; }
.flow-node.initiator { background: #edf7f5; }
.flow-node.end-node { background: #f1f5f9; cursor: default; }
.node-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 10px; }
.node-icon { width: 36px; height: 36px; display: grid; place-items: center; flex: none; border-radius: 10px; color: var(--node-color); background: color-mix(in srgb, var(--node-color) 12%, white); }
.node-icon svg { width: 20px; height: 20px; }
.node-title { font: inherit; font-weight: 650; font-size: 15px; line-height: 1.4; margin-bottom: 6px; overflow-wrap: anywhere; }
button.node-title { align-self: flex-start; background: none; border: 0; border-radius: 4px; padding: 0 2px; text-align: left; color: inherit; cursor: pointer; }
button.node-title:hover, button.node-title[aria-pressed='true'] { color: var(--accent); }
.node-badges { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 6px; }
.node-sub { font-size: 12px; line-height: 1.6; color: #526662; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; overflow-wrap: anywhere; }
/* ---- 分支：列间距拉开、列头成行且与链路分隔 ---- */
.branch-block { width: 100%; min-width: 0; background: #fff; border: 1px solid var(--flow-border); border-radius: 14px; padding: 12px; margin: 3px 0; }
.branch-head { cursor: pointer; padding: 8px; border-radius: 10px; display: flex; flex-direction: column; }
.branch-head:hover { background: #f4faf8; }
.branch-head.selected { outline: 2px solid var(--accent); outline-offset: 2px; }
.branch-cols { display: flex; gap: 12px; margin-top: 12px; overflow-x: auto; padding: 3px 3px 8px; }
.branch-col { flex: 1 0 228px; min-width: 0; background: #f5faf9; border: 1px solid var(--flow-border); border-radius: 10px; padding: 12px; }
.branch-col.selected { border-color: var(--accent); box-shadow: 0 0 0 2px #0f766e24; }
.branch-col-head { cursor: pointer; padding-bottom: 10px; border-bottom: 1px solid var(--flow-border); }
.branch-col-top { display: flex; align-items: center; gap: 6px; margin-bottom: 6px; }
.branch-index { display: grid; place-items: center; flex: none; min-width: 22px; height: 22px; border-radius: 7px; background: var(--accent-soft); color: var(--accent); font-size: 12px; font-weight: 650; }
button.branch-name { flex: 1; min-width: 0; margin: 0; align-self: center; }
.branch-cond { font-size: 12px; line-height: 1.65; color: #526662; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; overflow-wrap: anywhere; }
.branch-chain { display: flex; flex-direction: column; align-items: stretch; }
/* ---- 条件编辑 ---- */
.cond-title { font-size: 13px; color: #6b7280; line-height: 1.6; margin: 2px 0 12px; }
.cond-group-head { display: flex; gap: 6px; align-items: center; margin: 10px 0 8px; }
.cond-group-tag { background: #eff6ff; color: #1d4ed8; border: 1px solid #bfdbfe; border-radius: 6px; padding: 2px 8px; font-size: 12px; font-weight: 600; flex-shrink: 0; }
.cond-row { display: flex; gap: 8px; margin-bottom: 10px; align-items: center; }
.cond-approver { border: 1px dashed #d1d5db; border-radius: 10px; padding: 14px; margin-bottom: 14px; }
.cond-approver-head { align-items: center; margin-bottom: 8px; }
/* ---- 字段权限 / 键值对编辑 ---- */
.fp-row { display: flex; gap: 8px; margin-bottom: 10px; align-items: center; }
.kv-row { display: flex; gap: 8px; margin-bottom: 10px; align-items: center; }
/* ---- 流程测试预览 ---- */
.preview-result { margin-top: 16px; border-top: 1px solid #e5e7eb; padding-top: 12px; }
.preview-step { border: 1px solid #e5e7eb; border-radius: 10px; padding: 12px 14px; margin-bottom: 10px; background: #fff; }
.preview-step.sub { margin: 8px 0 0; background: #f8fafc; }
.preview-line { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; margin-bottom: 4px; }
.preview-handlers { font-size: 13px; }
.preview-branches { margin-top: 10px; display: flex; flex-direction: column; gap: 8px; }
.preview-branch { border: 1px dashed #d1d5db; border-radius: 8px; padding: 10px 12px; }
.preview-branch.matched { border-color: #16a34a; background: #f0fdf4; }
.preview-branch-head { display: flex; gap: 8px; align-items: center; margin-bottom: 4px; }
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
</style>
