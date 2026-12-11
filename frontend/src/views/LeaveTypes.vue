<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api.js'
import { useAppStore } from '../stores/app.js'
const store = useAppStore()

const types = ref([])
const loading = ref(false)
async function load() {
  loading.value = true
  try { types.value = await api('/api/leave-types') || [] }
  catch (e) { ElMessage.error('加载失败：' + e.message) }
  finally { loading.value = false }
}

const dialogVisible = ref(false)
const form = ref(blank())
function blank() {
  return { id: null, code: '', name: '', enabled: true, sortOrder: 0,
    needBalance: false, annualQuotaHours: null, accrualRule: '', flowCode: 'leave-approval',
    needAttachment: false, expireRuleText: '' }
}
const isEdit = computed(() => !!form.value.id)
function startCreate() { form.value = blank(); dialogVisible.value = true }
function startEdit(t) {
  form.value = {
    id: t.id, code: t.code, name: t.name, enabled: t.enabled !== false,
    sortOrder: t.sortOrder ?? 0, needBalance: !!t.needBalance,
    annualQuotaHours: t.annualQuotaHours ?? null, accrualRule: t.accrualRule || '',
    flowCode: t.flowCode || 'leave-approval', needAttachment: !!t.needAttachment,
    expireRuleText: t.expireRule ? JSON.stringify(t.expireRule) : '',
  }
  dialogVisible.value = true
}
/** expireRule 以 JSON 文本框填写（如 {"months":12,"notifyBeforeDays":7}），留空表示无有效期。 */
function parseExpireRule() {
  const text = (form.value.expireRuleText || '').trim()
  if (!text) return null
  try { return JSON.parse(text) }
  catch { throw new Error('有效期规则不是合法 JSON') }
}
async function save() {
  const f = form.value
  if (!f.name.trim()) { ElMessage.warning('请填写类型名称'); return }
  if (!isEdit.value && !f.code.trim()) { ElMessage.warning('请填写类型编码（如 MARRIAGE）'); return }
  if (!isEdit.value && !/^[A-Z0-9_]+$/.test(f.code.trim())) { ElMessage.warning('编码只允许大写字母、数字和下划线'); return }
  let expireRule
  try { expireRule = parseExpireRule() } catch (e) { ElMessage.warning(e.message); return }
  const body = {
    code: f.code.trim(), name: f.name.trim(), enabled: f.enabled,
    sortOrder: Number(f.sortOrder) || 0, needBalance: f.needBalance,
    annualQuotaHours: f.annualQuotaHours === '' || f.annualQuotaHours == null ? null : Number(f.annualQuotaHours),
    accrualRule: (f.accrualRule || '').trim(), flowCode: (f.flowCode || 'leave-approval').trim(),
    needAttachment: f.needAttachment, expireRule,
  }
  try {
    if (isEdit.value) await api(`/api/leave-types/${f.id}`, { method: 'PUT', body })
    else await api('/api/leave-types', { method: 'POST', body })
    ElMessage.success('假期类型已保存')
    dialogVisible.value = false
    await load()
  } catch (e) { ElMessage.error('保存失败：' + e.message) }
}
async function remove(t) {
  try {
    await ElMessageBox.confirm(`确定删除假期类型「${t.name}（${t.code}）」吗？已有申请使用该类型时无法删除。`, '删除假期类型', { type: 'warning' })
  } catch { return }
  try { await api(`/api/leave-types/${t.id}`, { method: 'DELETE' }); ElMessage.success('已删除'); await load() }
  catch (e) { ElMessage.error('删除失败：' + e.message) }
}
onMounted(load)
</script>
<template>
  <div class="card">
    <h2>假期类型管理</h2>
    <p>自定义请假子类型（如调休假、婚假、产假、丧假），每个类型可配年度定额、是否需要余额、是否需要证明、走哪条审批流。类型启用后出现在请假申请的子类型下拉中；编码创建后不可修改。</p>
    <div class="row">
      <el-button type="primary" @click="startCreate">新建类型</el-button>
      <el-button @click="load" :loading="loading">刷新</el-button>
    </div>
    <el-table :data="types" stripe style="width: 100%" v-loading="loading">
      <el-table-column prop="code" label="编码" width="140" />
      <el-table-column prop="name" label="名称" width="120" />
      <el-table-column label="启用" width="80">
        <template #default="{ row }"><el-tag :type="row.enabled === false ? 'info' : 'success'" size="small">{{ row.enabled === false ? '停用' : '启用' }}</el-tag></template>
      </el-table-column>
      <el-table-column label="需要余额" width="90">
        <template #default="{ row }">{{ row.needBalance ? '是' : '否' }}</template>
      </el-table-column>
      <el-table-column label="年度定额（小时）" width="130">
        <template #default="{ row }">{{ row.annualQuotaHours ?? '—' }}</template>
      </el-table-column>
      <el-table-column prop="flowCode" label="审批流编码" width="170" />
      <el-table-column label="需证明" width="80">
        <template #default="{ row }">{{ row.needAttachment ? '是' : '否' }}</template>
      </el-table-column>
      <el-table-column prop="sortOrder" label="排序" width="70" />
      <el-table-column label="操作" width="180">
        <template #default="{ row }">
          <el-button size="small" @click="startEdit(row)">编辑</el-button>
          <el-button v-if="store.isAdmin" size="small" type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <p v-if="!types.length && !loading" class="muted">暂无假期类型，请新建。</p>
  </div>

  <el-dialog v-model="dialogVisible" :title="isEdit ? '编辑假期类型' : '新建假期类型'" width="560px">
    <el-form :model="form" label-width="120px">
      <el-form-item label="编码">
        <el-input v-model="form.code" placeholder="如 MARRIAGE，大写字母/数字/下划线" :disabled="isEdit" />
        <span class="muted">创建后不可修改</span>
      </el-form-item>
      <el-form-item label="名称">
        <el-input v-model="form.name" placeholder="如 婚假" />
      </el-form-item>
      <el-form-item label="是否启用">
        <el-switch v-model="form.enabled" />
      </el-form-item>
      <el-form-item label="需要余额">
        <el-switch v-model="form.needBalance" />
        <span class="muted">需要余额的类型在审批前校验余额</span>
      </el-form-item>
      <el-form-item label="年度定额（小时）">
        <el-input-number v-model="form.annualQuotaHours" :min="0" :step="8" placeholder="留空表示不限额" style="width: 100%" />
      </el-form-item>
      <el-form-item label="额度来源">
        <el-input v-model="form.accrualRule" placeholder="如 按司龄 / 固定天数" />
      </el-form-item>
      <el-form-item label="审批流编码">
        <el-input v-model="form.flowCode" placeholder="如 marriage-approval，留空默认 leave-approval" />
      </el-form-item>
      <el-form-item label="需要证明">
        <el-switch v-model="form.needAttachment" />
        <span class="muted">如病假条、结婚证</span>
      </el-form-item>
      <el-form-item label="有效期规则（JSON）">
        <el-input v-model="form.expireRuleText" type="textarea" :rows="2" placeholder='如 {"months":12,"notifyBeforeDays":7}，留空表示无有效期' />
      </el-form-item>
      <el-form-item label="排序">
        <el-input-number v-model="form.sortOrder" :min="0" style="width: 100%" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
.muted { color: #6b7280; font-size: 13px; line-height: 1.6; }
</style>
