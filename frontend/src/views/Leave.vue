<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'

const store = useAppStore()

/** 审批类型与子类型（按后端 /api/approvals 约定）。 */
const typeOptions = [
  { value: 'LEAVE', label: '请假' },
  { value: 'OVERTIME', label: '加班' },
  { value: 'TRIP', label: '出差' },
  { value: 'MAKEUP', label: '补卡' },
]
/** 静态子类型：请假的 4 个值仅作接口失败时的回落；正常情况下请假子类型从 /api/leave-types 加载。 */
const STATIC_SUB_TYPE_OPTIONS = {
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
// 状态是通用值 PENDING_<节点编码>（流程可在「流程自定义」中调整）；旧版两步流程遗留 PENDING_DEPT/PENDING_HR
const statusLabel = r => {
  if (r.status === 'APPROVED') return '已通过'
  if (r.status === 'REJECTED') return '已驳回'
  if (r.status === 'CANCELLED') return '已撤销'
  if (r.status === 'DRAFT') return '草稿'
  if (r.status === 'PENDING_DEPT') return '待部门审批'
  if (r.status === 'PENDING_HR') return '待人事审批'
  if ((r.status || '').startsWith('PENDING')) return '待' + (r.currentStepName || '审批')
  return r.status
}
const statusType = r => r.status === 'APPROVED' ? 'success' : r.status === 'REJECTED' ? 'danger'
  : r.status === 'CANCELLED' ? 'info' : (r.status || '').startsWith('PENDING') ? 'warning' : 'info'
const typeLabel = t => typeOptions.find(o => o.value === t)?.label || t
/** 假期类型（GET /api/leave-types?enabled=true）：请假子类型下拉用它，取不到时回落到静态 4 项。 */
const leaveTypes = ref([])
const leaveSubTypeOptions = computed(() =>
  leaveTypes.value.length
    ? leaveTypes.value.map(t => ({ value: t.code, label: t.name }))
    : STATIC_SUB_TYPE_OPTIONS.LEAVE)
const subTypeOptionsFor = t => t === 'LEAVE' ? leaveSubTypeOptions.value : STATIC_SUB_TYPE_OPTIONS[t]
async function loadLeaveTypes() {
  try {
    const list = await api('/api/leave-types?enabled=true')
    leaveTypes.value = Array.isArray(list) ? list : []
    if (leaveTypes.value.length && !leaveSubTypeOptions.value.some(o => o.value === form.value.subType)) {
      form.value.subType = leaveSubTypeOptions.value[0].value
    }
  } catch { leaveTypes.value = [] } // 失败则静默回落到静态值
}
const subTypeLabel = (t, s) => subTypeOptionsFor(t)?.find(o => o.value === s)?.label || s || '—'
const stepLabel = s => ({ DEPT: '部门审批', HR: '人事审批' }[s] || s || '—')
const isPending = r => (r.status || '').startsWith('PENDING')

const activeTab = ref('mine')
const showAllTab = computed(() => store.isAdmin || store.isHr)
const showPendingTab = computed(() => store.isAdmin || store.isHr || store.isDeptManager)

const lists = reactive({
  mine: { records: [], total: 0, page: 1, size: 10 },
  pending: { records: [], total: 0, page: 1, size: 10 },
  all: { records: [], total: 0, page: 1, size: 10 },
})
const currentList = computed(() => lists[activeTab.value])
const detailMap = ref({})   // approvalId -> { history, currentTasks, ccNodes }
const historyLoading = ref({})

async function loadList(scope) {
  const l = lists[scope]
  try {
    const r = await api(`/api/approvals?scope=${scope}&page=${l.page}&size=${l.size}`)
    l.records = r.records || []
    l.total = r.total || 0
  } catch (e) { ElMessage.error('加载失败：' + e.message) }
}
/** 展开行时按需拉取审批时间线 GET /api/approvals/{id}（含 comments、fieldPermissions、currentTasks 的 buttons/rejectConfig/advanced）。 */
async function onExpand(row, expandedRows) {
  if (!expandedRows.includes(row) || detailMap.value[row.id]) return
  historyLoading.value[row.id] = true
  try {
    const r = await api(`/api/approvals/${row.id}`)
    detailMap.value[row.id] = { history: r.history || [], currentTasks: r.currentTasks || [], ccNodes: r.ccNodes || [], comments: r.comments || [], fieldPermissions: r.fieldPermissions || [] }
  } catch (e) { ElMessage.error('加载时间线失败：' + e.message) }
  finally { historyLoading.value[row.id] = false }
}
/** 当前节点字段权限（详情接口返回的 fieldPermissions）：HIDDEN 隐藏，VIEW 仅查看，EDIT 可编辑。 */
const detailFieldPerm = (row, field) => {
  const list = detailMap.value[row.id]?.fieldPermissions || []
  return list.find(p => p.field === field)?.permission || 'EDIT'
}
const detailFieldHidden = (row, field) => detailFieldPerm(row, field) === 'HIDDEN'
function refreshAll() { loadList('mine'); if (showPendingTab.value) loadList('pending'); if (showAllTab.value) loadList('all') }

/* ---------- 新建申请 ---------- */
const dialogVisible = ref(false)
const form = ref(blankForm())
function blankForm() {
  return { type: 'LEAVE', subType: 'ANNUAL', range: [], durationHours: 8, reason: '', makeupDate: '', punchTime: '' }
}
/** 流程里“发起人自选”节点（编码 -> 节点名），提交时须选人；选人下拉来自 /api/users/select。 */
const selfSelectNodes = ref({})
const selfSelected = ref({})
const selectUsers = ref([])
/** 请假按子类型走该类型配的 flowCode（取不到回落 leave-approval）；其余三类固定。 */
const flowCodeOfType = (t, subType) => {
  if (t === 'LEAVE') {
    return leaveTypes.value.find(x => x.code === (subType || form.value.subType))?.flowCode || 'leave-approval'
  }
  return { OVERTIME: 'overtime-approval', TRIP: 'trip-approval', MAKEUP: 'makeup-approval' }[t]
}
async function loadSelfSelect(type) {
  try {
    selfSelectNodes.value = await api(`/api/flows/${flowCodeOfType(type, form.value.subType)}/self-select-nodes`)
    selfSelected.value = {}
    if (Object.keys(selfSelectNodes.value).length) selectUsers.value = await api('/api/users/select')
  } catch { selfSelectNodes.value = {} }
}
function openSubmitDialog() {
  dialogVisible.value = true
  loadSelfSelect(form.value.type)
  loadPreviewForForm()
}
function onTypeChange() {
  form.value.subType = subTypeOptionsFor(form.value.type)[0].value
  loadOvertimeCalendar()
  loadSelfSelect(form.value.type)
  loadPreviewForForm()
}
/** 请假子类型切换时，流程预览与自选节点要按该子类型的 flowCode 重拉。 */
function onSubTypeChange() {
  if (form.value.type !== 'LEAVE') return
  loadSelfSelect(form.value.type)
  loadPreviewForForm()
}

/* ---------- 流程预览 + 发起人字段权限 ---------- */
const PREVIEW_KIND_LABEL = { APPROVER: '审批人', HANDLER: '办理人', CC: '抄送人', CONDITION: '条件分支', PARALLEL: '并行分支', INCLUSIVE: '包容分支', ROUTE: '路由分支', MESSAGE: '消息通知', EMAIL: '发送邮件', CARD: '卡片', DATA: '数据节点', SCRIPT: '脚本', SUBFLOW: '子流程', CONNECTOR: '连接器' }
const PREVIEW_STATE_LABEL = { DESIGN: '设计中', ENABLED: '启用中', DISABLED: '已停用', HISTORY: '历史版本' }
const previewPerms = ref({})   // field -> EDIT / VIEW / HIDDEN（来自预览接口的 initiatorFieldPermissions）
const flowPreviewVisible = ref(false)
const flowPreview = ref(null)
const flowPreviewLoading = ref(false)
const fieldPerm = f => previewPerms.value[f] || 'EDIT'
const fieldHidden = f => fieldPerm(f) === 'HIDDEN'
const fieldReadonly = f => fieldPerm(f) === 'VIEW'
const rangeHidden = computed(() => fieldHidden('startTime') && fieldHidden('endTime'))
const rangeReadonly = computed(() => fieldReadonly('startTime') || fieldReadonly('endTime'))
/** 类型选定后拉取预览（无参数，后端用当前用户数据），应用发起人字段权限；接口未就绪时静默忽略。 */
async function loadPreviewForForm() {
  try {
    const r = await api(`/api/flows/${flowCodeOfType(form.value.type, form.value.subType)}/preview`)
    const map = {}
    for (const p of r.initiatorFieldPermissions || []) map[p.field] = p.permission
    previewPerms.value = map
  } catch { previewPerms.value = {} }
}
async function openFlowPreview() {
  flowPreviewLoading.value = true
  flowPreviewVisible.value = true
  try { flowPreview.value = await api(`/api/flows/${flowCodeOfType(form.value.type, form.value.subType)}/preview`) }
  catch (e) { ElMessage.error('预览失败：' + e.message); flowPreview.value = null }
  finally { flowPreviewLoading.value = false }
}
/** 起止时间变化时自动按时长算小时（保留 1 位小数），之后仍可手动改。 */
function onRangeChange() {
  loadOvertimeCalendar()
  const [s, e] = form.value.range || []
  if (!s || !e) return
  const hours = (new Date(e) - new Date(s)) / 3600000
  form.value.durationHours = Math.max(0, Math.round(hours * 10) / 10)
}
/* ---------- 加班子类型：后端按节假日历自动判定，前端只读展示 ---------- */
const overtimeCalendar = ref({})
const overtimeJudged = computed(() => {
  const start = form.value.range?.[0]
  if (!start) return null
  const date = start.slice(0, 10)
  const ex = overtimeCalendar.value[date]
  if (ex?.statutory) return { value: 'HOLIDAY', label: `节假日加班（${ex.name}）` }
  const rest = ex ? ex.dayType !== 'ADJUSTED_WORKDAY'
    : [0, 6].includes(new Date(date + 'T00:00:00').getDay())
  if (rest) return { value: 'WEEKEND', label: ex ? `休息日加班（${ex.name}）` : '周末加班' }
  return { value: 'WEEKDAY', label: ex ? '工作日加班（调休上班）' : '工作日加班' }
})
async function loadOvertimeCalendar() {
  const start = form.value.range?.[0]
  if (!start) { overtimeCalendar.value = {}; return }
  const [y, m] = start.slice(0, 7).split('-').map(Number)
  overtimeCalendar.value = await api(`/api/work-calendar?year=${y}&month=${m}`).catch(() => ({}))
}
async function submit() {
  const f = form.value
  if (!f.range?.length) { ElMessage.warning('请选择起止时间'); return }
  if (!f.reason.trim()) { ElMessage.warning('请填写申请原因'); return }
  if (f.type === 'MAKEUP' && (!f.makeupDate || !f.punchTime)) { ElMessage.warning('补卡需填写补卡日期和打卡时间'); return }
  for (const [code, name] of Object.entries(selfSelectNodes.value)) {
    if (!selfSelected.value[code]) { ElMessage.warning(`请为「${name}」选择办理人`); return }
  }
  const body = {
    type: f.type, subType: f.subType,
    startTime: f.range[0], endTime: f.range[1],
    durationHours: Number(f.durationHours) || 0, reason: f.reason.trim(),
  }
  if (Object.keys(selfSelectNodes.value).length) body.selectedApprovers = selfSelected.value
  if (f.type === 'MAKEUP') { body.makeupDate = f.makeupDate; body.punchTime = f.punchTime }
  try {
    await api('/api/approvals', { method: 'POST', body })
    ElMessage.success('申请已提交')
    dialogVisible.value = false
    form.value = blankForm()
    loadList('mine')
  } catch (e) { ElMessage.error('提交失败：' + e.message) }
}

/* ---------- 审批 / 办理 / 驳回 / 转交 / 加签 / 退回 / 评论 ---------- */
const actionDialog = ref({ visible: false, id: null, mode: 'approve', comment: '', taskId: null, task: null, row: null, transferUserId: null, addSignUserIds: [], returnTarget: '', notifyOriginal: true })
function openAction(row, mode, taskId, task) {
  actionDialog.value = { visible: true, id: row.id, mode, comment: '', taskId: taskId || null, task: task || null, row, transferUserId: null, addSignUserIds: [], returnTarget: '', notifyOriginal: true }
  if (mode === 'transfer' || mode === 'add-sign') ensureSelectUsers()
  if (mode === 'return') {
    const opts = returnTargetOptions(row, task)
    actionDialog.value.returnTarget = opts[0]?.value || ''
  }
}
const actionTitle = () => ({ approve: '通过申请', reject: '驳回申请', handle: '办理申请', transfer: '转交申请', 'add-sign': '加签', return: '退回申请', comment: '添加评论' }[actionDialog.value.mode] || '审批')
const actionOkText = () => ({ approve: '确认通过', reject: '确认驳回', handle: '确认办理', transfer: '确认转交', 'add-sign': '确认加签', return: '确认退回', comment: '发表评论' }[actionDialog.value.mode] || '确认')
/** 意见是否必填：同意默认可选（仅当节点按钮配置明确要求时必填），拒绝默认必填；退回与评论必填。 */
const commentRequired = computed(() => {
  const { mode, task } = actionDialog.value
  if (mode === 'reject') return task?.buttons?.rejectOpinionRequired !== false
  if (mode === 'approve') return task?.buttons?.approveOpinionRequired === true
  if (mode === 'return' || mode === 'comment') return true
  return false
})
/** 退回目标：驳回配置的 rollbackNodeCode（优先）或历史时间线里的更早节点。 */
function returnTargetOptions(row, task) {
  const opts = []
  const seen = new Set()
  const hist = detailMap.value[row.id]?.history || []
  for (const h of hist) {
    if (h.step && !seen.has(h.step)) { seen.add(h.step); opts.push({ value: h.step, label: h.nodeName || stepLabel(h.step) }) }
  }
  const rb = task?.rejectConfig?.rollbackNodeCode
  if (rb && !seen.has(rb)) opts.unshift({ value: rb, label: '驳回配置节点（' + rb + '）' })
  return opts
}
async function ensureSelectUsers() {
  if (selectUsers.value.length) return
  try { selectUsers.value = await api('/api/users/select') } catch { /* 忽略 */ }
}
async function doAction() {
  const d = actionDialog.value
  const { id, mode, comment } = d
  if (commentRequired.value && !comment.trim()) { ElMessage.warning('请填写审批意见'); return }
  try {
    if (mode === 'transfer') {
      if (!d.transferUserId) { ElMessage.warning('请选择转交对象'); return }
      await api(`/api/approvals/${id}/transfer`, { method: 'POST', body: { toUserId: d.transferUserId, comment, notifyOriginal: d.notifyOriginal } })
      ElMessage.success('已转交')
    } else if (mode === 'add-sign') {
      if (!d.addSignUserIds.length) { ElMessage.warning('请选择加签人员'); return }
      await api(`/api/approvals/${id}/add-sign`, { method: 'POST', body: { userIds: d.addSignUserIds, comment } })
      ElMessage.success('已加签')
    } else if (mode === 'return') {
      if (!d.returnTarget) { ElMessage.warning('请选择退回目标节点'); return }
      await api(`/api/approvals/${id}/return`, { method: 'POST', body: { targetNodeCode: d.returnTarget, comment } })
      ElMessage.success('已退回')
    } else if (mode === 'comment') {
      await api(`/api/approvals/${id}/comment`, { method: 'POST', body: { comment } })
      ElMessage.success('评论已发表')
    } else {
      const body = { comment }
      if (d.taskId) body.taskId = d.taskId
      await api(`/api/approvals/${id}/${mode}`, { method: 'POST', body })
      ElMessage.success(mode === 'approve' ? '已通过' : mode === 'handle' ? '已办理' : '已驳回')
    }
    actionDialog.value.visible = false
    detailMap.value[id] = undefined
    refreshAll()
  } catch (e) { ElMessage.error('操作失败：' + e.message) }
}
/** 子流程草稿（DRAFT）：人工提交。 */
async function submitDraft(row) {
  try {
    await api(`/api/approvals/${row.id}/submit-draft`, { method: 'POST' })
    ElMessage.success('草稿已提交')
    refreshAll()
  } catch (e) { ElMessage.error('提交失败：' + e.message) }
}
async function cancelApply(row) {
  try {
    await ElMessageBox.confirm(`确定撤销「${typeLabel(row.type)}」申请吗？`, '撤销申请', { type: 'warning' })
  } catch { return }
  try {
    await api(`/api/approvals/${row.id}/cancel`, { method: 'POST' })
    ElMessage.success('已撤销')
    refreshAll()
  } catch (e) { ElMessage.error('撤销失败：' + e.message) }
}

onMounted(() => { loadLeaveTypes(); loadList('mine'); if (showPendingTab.value) loadList('pending'); if (showAllTab.value) loadList('all') })
</script>
<template>
  <div class="card">
    <h2>审批申请</h2>
    <p>请假 / 加班 / 出差 / 补卡统一走审批流（流程可在「流程自定义」中由管理员调整）；通过后自动进入考勤核对与假期余额扣减。点行首箭头可展开看当前待办与审批时间线。</p>
    <div class="row">
      <el-button type="primary" @click="openSubmitDialog">新建申请</el-button>
    </div>

    <el-tabs v-model="activeTab" @tab-change="s => loadList(s)">
      <el-tab-pane label="我的申请" name="mine" />
      <el-tab-pane v-if="showPendingTab" label="待我审批" name="pending" />
      <el-tab-pane v-if="showAllTab" label="全部申请" name="all" />
    </el-tabs>

    <el-table :data="currentList.records" stripe style="width: 100%" row-key="id" @expand-change="onExpand">
      <el-table-column type="expand">
        <template #default="{ row }">
          <div v-loading="historyLoading[row.id]" style="padding: 4px 24px">
            <div v-if="detailMap[row.id]">
              <p><strong>申请内容</strong></p>
              <p class="muted">
                <span v-if="!detailFieldHidden(row, 'subType')">类型：{{ typeLabel(row.type) }} / {{ subTypeLabel(row.type, row.subType) }}　</span><span v-if="!detailFieldHidden(row, 'startTime') && !detailFieldHidden(row, 'endTime')">起止：{{ row.startTime }} 至 {{ row.endTime }}　</span><span v-if="!detailFieldHidden(row, 'durationHours')">时长：{{ row.durationHours }} 小时　</span><span v-if="!detailFieldHidden(row, 'reason')">原因：{{ row.reason }}　</span><span v-if="row.type === 'MAKEUP' && row.makeupDate && !detailFieldHidden(row, 'makeupDate')">补卡日期：{{ row.makeupDate }}　</span><span v-if="row.type === 'MAKEUP' && row.punchTime && !detailFieldHidden(row, 'punchTime')">打卡时间：{{ row.punchTime }}</span>
              </p>
            </div>
            <div v-if="detailMap[row.id]?.currentTasks?.length">
              <p><strong>当前待办</strong></p>
              <div v-for="t in detailMap[row.id].currentTasks" :key="t.taskId" class="row">
                <el-tag :type="t.kind === 'HANDLER' ? 'warning' : ''">{{ t.kind === 'HANDLER' ? '办理' : '审批' }} · {{ t.nodeName }}</el-tag>
                <span class="muted">办理人：{{ t.handlers.map(h => h.name).join('、') || '无（待自动处理或转交）' }}</span>
                <template v-if="activeTab === 'pending' && isPending(row)">
                  <el-button v-if="t.kind === 'HANDLER'" size="small" type="primary" @click="openAction(row, 'handle', t.taskId, t)">办理</el-button>
                  <template v-else>
                    <el-button size="small" type="primary" @click="openAction(row, 'approve', t.taskId, t)">通过</el-button>
                    <el-button size="small" type="danger" @click="openAction(row, 'reject', t.taskId, t)">驳回</el-button>
                  </template>
                  <el-button v-if="t.advanced?.allowTransfer !== false" size="small" @click="openAction(row, 'transfer', t.taskId, t)">转交</el-button>
                  <el-button v-if="t.advanced?.allowAddSign" size="small" @click="openAction(row, 'add-sign', t.taskId, t)">加签</el-button>
                  <el-button v-if="t.advanced?.allowReturn" size="small" @click="openAction(row, 'return', t.taskId, t)">退回</el-button>
                  <el-button v-if="t.advanced?.allowComment !== false" size="small" @click="openAction(row, 'comment', t.taskId, t)">评论</el-button>
                </template>
              </div>
            </div>
            <div v-if="detailMap[row.id]?.ccNodes?.length">
              <p><strong>抄送</strong></p>
              <p v-for="c in detailMap[row.id].ccNodes" :key="c.name" class="muted">{{ c.name }}（{{ c.afterName }}）：{{ c.userNames || '—' }}</p>
            </div>
            <div v-if="detailMap[row.id]?.comments?.length">
              <p><strong>评论</strong></p>
              <p v-for="c in detailMap[row.id].comments" :key="(c.createdAt || '') + c.operatorName" class="muted">{{ c.operatorName }}：{{ c.comment }}（{{ c.createdAt }}）</p>
            </div>
            <el-timeline v-if="detailMap[row.id]?.history?.length">
              <el-timeline-item v-for="h in detailMap[row.id].history" :key="(h.decidedAt || '') + (h.step || '')" :timestamp="h.decidedAt">
                {{ h.nodeName || stepLabel(h.step) }} · {{ h.approverName }}：{{ h.decision }}<span v-if="h.comment"> — {{ h.comment }}</span>
              </el-timeline-item>
            </el-timeline>
            <p v-else-if="!detailMap[row.id]?.currentTasks?.length" class="muted">暂无审批记录</p>
          </div>
        </template>
      </el-table-column>
      <el-table-column v-if="activeTab !== 'mine'" prop="applicantName" label="申请人" width="100" />
      <el-table-column prop="department" label="部门" width="100" />
      <el-table-column label="类型" width="130">
        <template #default="{ row }">{{ typeLabel(row.type) }} / {{ subTypeLabel(row.type, row.subType) }}</template>
      </el-table-column>
      <el-table-column label="起止时间" min-width="210">
        <template #default="{ row }">{{ row.startTime }} 至 {{ row.endTime }}</template>
      </el-table-column>
      <el-table-column prop="durationHours" label="时长（小时）" width="110" />
      <el-table-column prop="reason" label="原因" min-width="120" />
      <el-table-column label="状态" width="130">
        <template #default="{ row }">
          <el-tag :type="statusType(row)">{{ statusLabel(row) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="当前环节" width="130">
        <template #default="{ row }">{{ isPending(row) ? (row.currentStepName || stepLabel(row.currentStep)) : '—' }}</template>
      </el-table-column>
      <el-table-column prop="createdAt" label="提交时间" width="170" />
      <el-table-column label="操作" width="230">
        <template #default="{ row }">
          <template v-if="activeTab === 'pending' && isPending(row)">
            <el-button size="small" type="primary" @click="openAction(row, 'approve')">通过</el-button>
            <el-button size="small" type="danger" @click="openAction(row, 'reject')">驳回</el-button>
          </template>
          <el-button v-if="row.status === 'DRAFT'" size="small" type="primary" @click="submitDraft(row)">提交</el-button>
          <el-button v-if="activeTab === 'mine' && isPending(row)" size="small" @click="cancelApply(row)">撤销</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      :current-page="currentList.page" :page-size="currentList.size" :total="currentList.total"
      layout="total, prev, pager, next" style="margin-top: 12px"
      @current-change="p => { currentList.page = p; loadList(activeTab) }" />
  </div>

  <!-- 新建申请 -->
  <el-dialog v-model="dialogVisible" title="新建申请" width="560px">
    <el-form :model="form" label-width="100px">
      <el-form-item label="申请类型">
        <el-select v-model="form.type" @change="onTypeChange" style="width: 100%">
          <el-option v-for="o in typeOptions" :key="o.value" :value="o.value" :label="o.label" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="!fieldHidden('subType')" label="子类型">
        <span v-if="form.type === 'OVERTIME'" class="muted">
          系统判定：{{ overtimeJudged ? overtimeJudged.label : '选好起止时间后按节假日历自动判定' }}（后端以日历为准）
        </span>
        <el-select v-else v-model="form.subType" :disabled="fieldReadonly('subType')" style="width: 100%" @change="onSubTypeChange">
          <el-option v-for="o in subTypeOptionsFor(form.type)" :key="o.value" :value="o.value" :label="o.label" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="!rangeHidden" label="起止时间">
        <el-date-picker v-model="form.range" type="datetimerange" range-separator="至"
          start-placeholder="开始时间" end-placeholder="结束时间" value-format="YYYY-MM-DDTHH:mm:ss"
          :disabled="rangeReadonly" @change="onRangeChange" style="width: 100%" />
      </el-form-item>
      <el-form-item v-if="!fieldHidden('durationHours')" label="时长（小时）">
        <el-input-number v-model="form.durationHours" :min="0" :step="0.5" :precision="1" :disabled="fieldReadonly('durationHours')" />
        <span class="muted">起止时间变化时自动计算，也可手动修改</span>
      </el-form-item>
      <template v-if="form.type === 'MAKEUP'">
        <el-form-item v-if="!fieldHidden('makeupDate')" label="补卡日期">
          <el-date-picker v-model="form.makeupDate" type="date" value-format="YYYY-MM-DD" placeholder="选择补卡日期" :disabled="fieldReadonly('makeupDate')" style="width: 100%" />
        </el-form-item>
        <el-form-item v-if="!fieldHidden('punchTime')" label="打卡时间">
          <el-time-picker v-model="form.punchTime" value-format="HH:mm:ss" format="HH:mm:ss" placeholder="选择打卡时间" :disabled="fieldReadonly('punchTime')" style="width: 100%" />
        </el-form-item>
      </template>
      <template v-if="Object.keys(selfSelectNodes).length">
        <el-form-item v-for="(name, code) in selfSelectNodes" :key="code" :label="name">
          <el-select v-model="selfSelected[code]" placeholder="请选择办理人" style="width: 100%">
            <el-option v-for="u in selectUsers" :key="u.id" :value="u.id" :label="(u.displayName || u.username) + (u.department ? '（' + u.department + '）' : '')" />
          </el-select>
        </el-form-item>
      </template>
      <el-form-item v-if="!fieldHidden('reason')" label="原因">
        <el-input v-model="form.reason" type="textarea" :rows="3" placeholder="请填写申请原因" :disabled="fieldReadonly('reason')" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button @click="openFlowPreview">预览流程</el-button>
      <el-button type="primary" @click="submit">提交申请</el-button>
    </template>
  </el-dialog>

  <!-- 流程预览 -->
  <el-dialog v-model="flowPreviewVisible" title="流程预览" width="640px">
    <div v-loading="flowPreviewLoading">
      <template v-if="flowPreview">
        <p><strong>{{ flowPreview.flowName }}</strong>
          <el-tag v-if="flowPreview.versionState" size="small" style="margin-left: 8px">{{ PREVIEW_STATE_LABEL[flowPreview.versionState] || flowPreview.versionState }}</el-tag>
        </p>
        <p v-if="flowPreview.initiatorFieldPermissions?.length" class="muted">发起人字段权限：{{ flowPreview.initiatorFieldPermissions.map(p => p.field + '：' + ({ EDIT: '可编辑', VIEW: '仅查看', HIDDEN: '隐藏' }[p.permission] || p.permission)).join('、') }}</p>
        <div v-for="st in flowPreview.steps || []" :key="st.id" style="border: 1px solid #e5e7eb; border-radius: 10px; padding: 12px 14px; margin-bottom: 10px">
          <div class="row">
            <el-tag size="small">{{ PREVIEW_KIND_LABEL[st.kind] || st.kind }}</el-tag>
            <strong>{{ st.name }}</strong>
            <span class="muted">{{ st.ruleText || st.summary || '' }}</span>
          </div>
          <p class="muted">办理人：{{ (st.handlers || []).map(h => h.name).join('、') || '—' }}</p>
          <div v-if="st.branches?.length">
            <div v-for="b in st.branches" :key="b.name" :style="{ border: b.matched ? '1px solid #16a34a' : '1px dashed #d1d5db', background: b.matched ? '#f0fdf4' : '#f8fafc', borderRadius: '8px', padding: '10px 12px', marginTop: '8px' }">
              <div class="row"><strong>{{ b.name }}</strong><el-tag v-if="b.matched" type="success" size="small">命中</el-tag><el-tag v-else type="info" size="small">不命中</el-tag></div>
              <div v-for="n in b.nodes || []" :key="n.id" class="row" style="margin-top: 6px; margin-bottom: 0">
                <el-tag size="small">{{ PREVIEW_KIND_LABEL[n.kind] || n.kind }}</el-tag>
                <strong>{{ n.name }}</strong>
                <span class="muted">办理人：{{ (n.handlers || []).map(h => h.name).join('、') || '—' }}</span>
              </div>
            </div>
          </div>
        </div>
        <p v-if="!(flowPreview.steps || []).length" class="muted">该流程暂无步骤。</p>
      </template>
      <p v-else-if="!flowPreviewLoading" class="muted">暂无预览数据</p>
    </div>
  </el-dialog>

  <!-- 通过 / 办理 / 驳回 / 转交 / 加签 / 退回 / 评论 -->
  <el-dialog v-model="actionDialog.visible" :title="actionTitle()" width="460px">
    <el-form label-width="80px">
      <el-form-item v-if="actionDialog.mode === 'transfer'" label="转交对象">
        <el-select v-model="actionDialog.transferUserId" placeholder="选择转交对象" style="width: 100%">
          <el-option v-for="u in selectUsers" :key="u.id" :value="u.id" :label="(u.displayName || u.username) + (u.department ? '（' + u.department + '）' : '')" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="actionDialog.mode === 'add-sign'" label="加签人员">
        <el-select v-model="actionDialog.addSignUserIds" multiple placeholder="选择加签人员" style="width: 100%">
          <el-option v-for="u in selectUsers" :key="u.id" :value="u.id" :label="(u.displayName || u.username) + (u.department ? '（' + u.department + '）' : '')" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="actionDialog.mode === 'return'" label="退回目标">
        <el-select v-model="actionDialog.returnTarget" placeholder="选择退回节点" style="width: 100%">
          <el-option v-for="o in returnTargetOptions(actionDialog.row, actionDialog.task)" :key="o.value" :value="o.value" :label="o.label" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="actionDialog.mode === 'transfer'" label="通知原审批人">
        <el-checkbox v-model="actionDialog.notifyOriginal">转交后通知原审批人</el-checkbox>
      </el-form-item>
      <el-form-item label="审批意见">
        <el-input v-model="actionDialog.comment" type="textarea" :rows="3" :placeholder="commentRequired ? '必填，写给申请人的意见' : '可选，写给申请人的意见'" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="actionDialog.visible = false">取消</el-button>
      <el-button :type="actionDialog.mode === 'reject' ? 'danger' : 'primary'" @click="doAction">{{ actionOkText() }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
</style>
