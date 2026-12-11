<script setup>
import { Plus } from '@element-plus/icons-vue'

defineProps({
  groups: { type: Array, required: true },
  kinds: { type: Object, required: true },
  open: Boolean,
  readonly: Boolean,
})
defineEmits(['toggle', 'insert'])
</script>

<template>
  <div class="plus-row" :class="{ readonly }">
    <button v-if="!readonly" type="button" class="plus-btn" aria-label="添加节点" title="添加节点" :aria-expanded="open" @click="$emit('toggle')">
      <Plus aria-hidden="true" />
    </button>
    <div v-if="open && !readonly" class="plus-menu">
      <strong>添加节点</strong>
      <div v-for="group in groups" :key="group.label">
        <div class="group-label">{{ group.label }}</div>
        <div class="group-items">
          <button v-for="item in group.items" :key="item.kind + item.label" type="button" :style="{ '--item-color': kinds[item.kind].color }" @click="$emit('insert', item)">
            <component :is="kinds[item.kind].icon" aria-hidden="true" />{{ item.label }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.plus-row { display: flex; flex-direction: column; align-items: center; justify-content: center; max-width: 100%; padding: 10px 0; min-height: 52px; position: relative; }
.plus-row.readonly { min-height: 26px; }
.plus-row::before { content: ''; position: absolute; inset-block: 0; left: calc(50% - 1px); width: 2px; background: #b3d5d0; }
.plus-btn { position: relative; display: grid; place-items: center; width: 30px; height: 30px; padding: 0; border-radius: 50%; border: 1px solid #a2c9c4; background: #fff; color: var(--accent); cursor: pointer; }
.plus-btn svg { width: 16px; height: 16px; }
.plus-btn:hover, .plus-btn[aria-expanded='true'] { background: var(--accent); color: #fff; }
.plus-menu { position: relative; display: grid; gap: 9px; width: min(100%, 420px); margin-top: 8px; padding: 12px; border: 1px solid #d3e4e1; border-radius: 12px; background: #fff; box-shadow: 0 6px 18px #18373416; font-size: 13px; }
.group-label { margin-bottom: 4px; color: #526662; font-size: 12px; }
.group-items { display: flex; flex-wrap: wrap; gap: 5px; }
.group-items button { display: inline-flex; align-items: center; gap: 5px; border: 1px solid #dce7e6; border-radius: 7px; padding: 5px 7px; background: #fff; color: #253e3a; font: inherit; text-align: left; cursor: pointer; }
.group-items button:hover { border-color: var(--item-color); }
.group-items svg { width: 15px; height: 15px; color: var(--item-color); flex: none; }
button:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
</style>
