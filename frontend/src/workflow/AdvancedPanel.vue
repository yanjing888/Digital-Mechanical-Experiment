<script setup>
import { computed, reactive, ref, useId, watch } from 'vue'
import { call } from './api.js'
import ToastNotice from './ToastNotice.vue'
import TablePagination from './TablePagination.vue'
import TablePageSize from './TablePageSize.vue'
import { usePagination } from './pagination.js'
const props = defineProps({ run: Object, runs: Array, teacher: Boolean, tab: String, teacherMode: String, sid: String })
const emit = defineEmits(['updated', 'selected'])
const studentInputId = useId()
const busy = ref(false), error = ref(''), notice = ref('')
const retake = reactive({ name: '', reason: '', members: [] })
const reason = ref('')
const students = ref([]), selectedClass = ref(''), query = ref(''), loadingStudents = ref(false), rosterError = ref('')
const selectedMajor = ref(''), memberScope = ref('original')
const majors = computed(() => [...new Set(students.value.map(s => s.major).filter(Boolean))])
const classes = computed(() => [...new Set(students.value.filter(s => !selectedMajor.value || s.major === selectedMajor.value).map(s => s.cls).filter(Boolean))])
const eligible = computed(() => students.value.filter(s => (!selectedMajor.value || s.major === selectedMajor.value) && (!selectedClass.value || s.cls === selectedClass.value) && (memberScope.value !== 'original' || originalIds.value.has(s.sid))))
const chosenStudents = computed(() => students.value.filter(s => retake.members.includes(s.sid)))
const originalIds = computed(() => new Set((props.run.members || []).map(s => s.sid)))
const allFilteredSelected = computed(() => filteredStudents.value.length > 0 && filteredStudents.value.every(s => retake.members.includes(s.sid)))
const someFilteredSelected = computed(() => !allFilteredSelected.value && filteredStudents.value.some(s => retake.members.includes(s.sid)))
function toggleFiltered() {
  const ids = new Set(retake.members)
  filteredStudents.value.forEach(s => allFilteredSelected.value ? ids.delete(s.sid) : ids.add(s.sid))
  retake.members = [...ids]
}
function selectOriginalMembers() {
  const original = students.value.filter(s => originalIds.value.has(s.sid))
  const reference = original.find(s => s.sid === props.run.retakeRequest?.by) || original[0]
  selectedMajor.value = ''; selectedClass.value = reference?.cls || ''; memberScope.value = 'original'; query.value = ''
  retake.members = original.filter(s => !selectedClass.value || s.cls === selectedClass.value).map(s => s.sid)
}
function showAllStudents() { selectedMajor.value = ''; selectedClass.value = ''; memberScope.value = 'all'; query.value = '' }
function removeMember(sid) { retake.members = retake.members.filter(id => id !== sid) }
const filteredStudents = computed(() => eligible.value.filter(s => `${s.name} ${s.sid}`.toLowerCase().includes(query.value.trim().toLowerCase())))
const { page, pageSize, pagedRows: pagedStudents } = usePagination(filteredStudents, [selectedMajor, selectedClass, memberScope, query, () => props.run.id])
watch(selectedMajor, () => { if (selectedClass.value && !classes.value.includes(selectedClass.value)) selectedClass.value = '' })
const stamp = t => t ? new Date(t).toLocaleString('zh-CN', { hour12: false }) : '—'
watch(() => props.run.id, async id => {
  Object.assign(retake, { name: '课堂重做临时组', reason: '', members: [] })
  reason.value = ''; error.value = ''; notice.value = ''
  students.value = []; selectedClass.value = ''; rosterError.value = ''; loadingStudents.value = true
  try {
    const result = await call(`/runs/${id}/retake-students`)
    if (props.run.id !== id) return
    students.value = result; selectOriginalMembers()
    if (props.run.retakeRequest?.status === 'pending') {
      retake.reason = props.run.retakeRequest.reason || ''
    }
  } catch (e) { if (props.run.id === id) rosterError.value = e.message }
  finally { if (props.run.id === id) loadingStudents.value = false }
}, { immediate: true })
async function send(path, body = {}, selected = false) {
  if (busy.value) return
  busy.value = true; error.value = ''; notice.value = ''
  const originalId = props.run.id
  try {
    const result = await call(`/runs/${originalId}/${path}`, 'POST', { ...body, revision: props.run.revision })
    if (props.run.id !== originalId) return
    emit(selected ? 'selected' : 'updated', result)
    notice.value = '已保存'
  } catch (e) { error.value = e.message } finally { busy.value = false }
}
function clearToast() { if (error.value) error.value = ''; else if (rosterError.value) rosterError.value = ''; else notice.value = '' }
</script>
<template>
  <section class="wf-panel advanced-panel">
    <ToastNotice :message="error || rosterError || notice" :type="error || rosterError ? 'error' : 'success'" @close="clearToast" />
    <template v-if="teacher && teacherMode === 'retake'">
      <p v-if="run.retakeRequest?.status === 'pending'">重做申请：{{ run.retakeRequest.reason }}</p>
      <p v-else-if="run.retakeRequest?.status === 'rejected'">未安排重做：{{ run.retakeRequest.reason }}</p>
      <p v-else-if="run.retakeRequest?.status === 'arranged'">已建立新的重做记录。</p>
      <fieldset class="retake-layout" :disabled="busy || loadingStudents">
        <section class="retake-picker" aria-label="选择重做学生" :aria-busy="loadingStudents">
          <header class="retake-section-head"><h3>选择学生</h3><div class="retake-picker-actions"><button type="button" class="wf-text-button" @click="showAllStudents">查看全部学生</button><button type="button" class="wf-text-button" :disabled="!students.some(s => originalIds.has(s.sid)) || !!rosterError" @click="selectOriginalMembers">恢复原组选择</button></div></header>
          <div class="retake-filters">
            <label>专业<select v-model="selectedMajor" aria-label="重做学生专业"><option value="">全部专业</option><option v-for="major in majors" :key="major" :value="major">{{ major }}</option></select></label>
            <label>班级<select v-model="selectedClass" aria-label="重做学生班级"><option value="">全部班级</option><option v-for="cls in classes" :key="cls" :value="cls">{{ cls }}</option></select></label>
            <label>人员范围<select v-model="memberScope" aria-label="重做学生人员范围"><option value="original">原组成员</option><option value="all">全部学生</option></select></label>
            <label>搜索学生<input v-model="query" type="search" placeholder="姓名或学号"></label>
          </div>
          <div class="retake-table-wrap">
            <table class="retake-table" aria-label="可安排重做的学生">
              <thead><tr><th><input type="checkbox" aria-label="选择当前筛选的全部学生" :checked="allFilteredSelected" :indeterminate="someFilteredSelected" :disabled="!filteredStudents.length || !!rosterError" @change="toggleFiltered"></th><th>姓名</th><th>学号</th><th>专业</th><th>班级</th><th>人员范围</th></tr></thead>
              <tbody><tr v-for="m in pagedStudents" :key="m.sid" :class="{ 'is-selected': retake.members.includes(m.sid) }">
                <td><input :id="studentInputId + m.sid" v-model="retake.members" type="checkbox" :value="m.sid" :aria-label="'选择' + m.name"></td>
                <td><label :for="studentInputId + m.sid" class="retake-student-name">{{ m.name }}</label></td><td>{{ m.sid }}</td><td>{{ m.major || '—' }}</td><td>{{ m.cls || '—' }}</td>
                <td><span v-if="run.retakeRequest?.status === 'pending' && run.retakeRequest.by === m.sid" class="retake-member-tag">申请人</span><span v-else>{{ originalIds.has(m.sid) ? '原组成员' : '其他学生' }}</span></td>
              </tr><tr v-if="!filteredStudents.length"><td colspan="6" class="retake-empty">{{ loadingStudents ? '正在加载学生名单…' : rosterError ? '学生名单加载失败，请重新进入本页' : !students.length ? '系统暂无学生名单' : '没有匹配的学生' }}</td></tr></tbody>
            </table>
          </div>
          <TablePagination v-model:page="page" :total="filteredStudents.length" :page-size="pageSize" :disabled="busy || loadingStudents" label="重做学生名单分页"><template #page-size><TablePageSize v-model="pageSize" compact :disabled="busy || loadingStudents" label="重做学生每页条数" /></template></TablePagination>
        </section>
        <section class="retake-arrangement" aria-label="确认重做安排">
          <header class="retake-section-head"><h3>已选成员 <span>{{ retake.members.length }}</span></h3><button type="button" class="wf-text-button" :disabled="!retake.members.length" @click="retake.members = []">清空</button></header>
          <ul v-if="chosenStudents.length" class="retake-chosen"><li v-for="m in chosenStudents" :key="m.sid" :title="`${m.name} · ${m.sid} · ${m.major || '未填写专业'} · ${m.cls || '未填写班级'}`"><div><strong>{{ m.name }}</strong><span>{{ m.sid }}</span></div><button type="button" :aria-label="'移除' + m.name" @click="removeMember(m.sid)">×</button></li></ul>
          <p v-else class="retake-empty">从左侧选择需要重做的学生</p>
          <div class="retake-fields"><label>临时组名称<input v-model="retake.name" required></label><label>重做安排依据<textarea v-model="retake.reason" rows="3" placeholder="填写需要重做的原因与安排" required></textarea></label></div>
          <div class="retake-submit"><button type="button" class="btn btn-primary" :disabled="!retake.members.length || !retake.name.trim() || !retake.reason.trim() || !!rosterError" @click="send('retake', retake, true)">{{ busy ? '正在建立…' : `建立重做记录${retake.members.length ? ' · ' + retake.members.length + ' 人' : ''}` }}</button><button v-if="run.retakeRequest?.status === 'pending'" type="button" class="wf-text-button" :disabled="!retake.reason.trim()" @click="send('retake-request/reject', { reason: retake.reason })">不安排重做</button></div>
        </section>
      </fieldset>
    </template>
    <template v-else-if="teacher && teacherMode === 'assist'">
      <div class="wf-actions"><button class="btn btn-primary" :disabled="busy || !run.reports.length" @click="send('similarity')">检查组内报告相似度</button></div>
      <p v-if="!run.reports.length" class="wf-empty wf-empty--inline">暂无报告可分析</p>
      <article v-for="r in run.reports" :key="r.id" class="report-card report-card--assist">
        <h3>{{ run.members.find(m => m.sid === r.sid)?.name || r.sid }} · v{{ r.version }}</h3>
        <button class="btn btn-ghost" :disabled="busy || r.parseStatus !== 'ready'" @click="send(`ai/${r.id}`)">生成 AI 评阅建议</button>
        <p v-if="r.parseStatus !== 'ready'">需人工查看原件</p>
        <div v-if="r.ai"><strong>{{ r.ai.score == null ? '待复核' : `${r.ai.score} 分` }}</strong><p class="ai-comment">{{ r.ai.comment }}</p><small>{{ stamp(r.aiAt) }}</small></div>
        <div v-if="r.foreignDataEvidence?.length" class="wf-message error"><p v-for="e in r.foreignDataEvidence">{{ e.groupName }} · {{ e.note }}</p></div>
        <div v-if="r.similarity"><strong>相似度 {{ r.similarity.maxPercent }}%</strong><p>{{ r.similarity.flagged ? `建议扣 ${r.similarity.suggestedDeduction} 分（需复核）` : '未标记雷同' }}</p></div>
      </article>
    </template>
    <template v-else-if="!teacher && tab === 'operation'">
      <h3>申请重做</h3>
      <fieldset :disabled="busy"><label>重做原因<textarea v-model="reason" rows="2"></textarea></label><button class="btn btn-ghost" @click="send('retake-request', { reason })">提交申请</button></fieldset>
    </template>
  </section>
</template>
<style>
.retake-students{max-height:360px;overflow:auto;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));padding:12px;background:#f5f8f9;border-radius:8px}.advanced-panel fieldset>label{margin-bottom:16px}.advanced-panel fieldset>label>input,.advanced-panel fieldset>label>select{display:block;margin-top:8px}
.advanced-panel{margin-top:0;border-top:0;border-radius:0 0 14px 14px}.ai-comment{white-space:pre-wrap}.advanced-panel label{display:block}.report-card--assist{margin-top:16px;padding:18px}.wf-empty--inline{padding:16px;margin:8px 0;text-align:left;background:#f5f8f9;border-radius:8px;color:#70828a}
</style>
<style scoped>
.retake-layout { display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 360px); gap: 24px; align-items: start; }
.retake-picker, .retake-arrangement { min-width: 0; }
.retake-section-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 16px; }
.retake-section-head h3 { margin: 0; font-size: 16px; }
.retake-section-head h3 span { margin-left: 6px; color: #327987; font-variant-numeric: tabular-nums; }
.retake-picker-actions { display: flex; flex-wrap: wrap; gap: 12px; }
.retake-filters { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; margin-bottom: 14px; }
.retake-filters label, .retake-fields label { display: grid; gap: 7px; color: #52666f; font-size: 13px; }
.retake-layout input:not([type=checkbox]), .retake-layout select, .retake-layout textarea { width: 100%; box-sizing: border-box; min-width: 0; }
.retake-class-note { margin: -4px 0 12px; font-size: 12px; color: #647980; }
.retake-table-wrap { overflow: auto; max-height: 440px; border: 1px solid #dce6e9; border-radius: 6px; }
.retake-table { width: 100%; min-width: 600px; border-collapse: separate; border-spacing: 0; font-size: 13px; font-variant-numeric: tabular-nums; }
.retake-table :is(th, td) { padding: 11px 12px; border: 0; border-bottom: 1px solid #e5edef; text-align: left; vertical-align: middle; }
.retake-table th { position: sticky; top: 0; z-index: 1; background: #f3f7f9; color: #52666f; font-weight: 500; white-space: nowrap; }
.retake-table :is(th, td):first-child { width: 34px; padding-right: 0; }
.retake-table input[type=checkbox] { width: 16px; height: 16px; margin: 0; accent-color: #327987; vertical-align: middle; cursor: pointer; }
.retake-table td:last-child { color: #647980; font-size: 12px; white-space: nowrap; }
.retake-table tr:last-child td { border-bottom: 0; }
.retake-table tbody tr:hover { background: #f7fafb; }
.retake-table tr.is-selected { background: #edf6f7; }
.retake-student-name { cursor: pointer; padding-block: 4px; color: #223945; font-weight: 500; }
.retake-member-tag { color: #327987; font-weight: 600; }
.retake-list-summary { padding-top: 12px; color: #647980; font-size: 12px; }
.retake-arrangement { border-left: 1px solid #e1e9ed; padding-left: 24px; }
.retake-chosen { display: flex; flex-wrap: wrap; align-content: flex-start; gap: 8px; list-style: none; padding: 2px 4px 2px 0; margin: 0 0 18px; max-height: 176px; overflow: auto; }
.retake-chosen li { display: flex; align-items: center; justify-content: space-between; gap: 6px; max-width: 100%; box-sizing: border-box; padding: 6px 7px 6px 10px; border: 1px solid #d6e5e8; border-radius: 6px; background: #f1f7f8; }
.retake-chosen li > div { display: grid; gap: 4px; min-width: 0; overflow-wrap: anywhere; }
.retake-chosen strong { font-size: 14px; font-weight: 500; }
.retake-chosen span { color: #647980; font-size: 12px; }
.retake-chosen button { flex-shrink: 0; width: 30px; height: 30px; padding: 0; border: 0; border-radius: 4px; background: transparent; color: #647980; font-size: 20px; cursor: pointer; }
.retake-chosen button:hover { background: #edf3f5; color: #223945; }
.retake-layout .retake-empty { padding: 24px 12px; margin: 0 0 16px; text-align: center; color: #647980; font-size: 13px; }
.retake-fields { display: grid; gap: 16px; }
.retake-submit { display: flex; flex-wrap: wrap; align-items: center; gap: 14px; padding-top: 20px; }
.retake-submit .btn { font-size: 13px; min-height: 36px; }
@media (max-width: 1050px) { .retake-layout { grid-template-columns: minmax(0, 1fr); } .retake-arrangement { border-left: 0; border-top: 1px solid #e1e9ed; padding: 20px 0 0; } }
@media (max-width: 480px) { .retake-filters { grid-template-columns: minmax(0, 1fr); } }
</style>
