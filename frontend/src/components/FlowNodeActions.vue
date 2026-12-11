<script setup>
import { ArrowDown, ArrowUp, CopyDocument, Delete } from '@element-plus/icons-vue'

defineProps({
  canMove: Boolean,
  first: Boolean,
  last: Boolean,
  copyLabel: String,
  deleteLabel: { type: String, default: '删除' },
  deleteDisabled: Boolean,
})
defineEmits(['move', 'copy', 'remove'])
</script>

<template>
  <span class="node-actions">
    <button v-if="canMove" type="button" aria-label="上移" title="上移" :disabled="first" @click.stop="$emit('move', -1)"><ArrowUp aria-hidden="true" /></button>
    <button v-if="canMove" type="button" aria-label="下移" title="下移" :disabled="last" @click.stop="$emit('move', 1)"><ArrowDown aria-hidden="true" /></button>
    <button v-if="copyLabel" type="button" :aria-label="copyLabel" :title="copyLabel" @click.stop="$emit('copy')"><CopyDocument aria-hidden="true" /></button>
    <button type="button" class="remove" :aria-label="deleteLabel" :title="deleteLabel" :disabled="deleteDisabled" @click.stop="$emit('remove')"><Delete aria-hidden="true" /></button>
  </span>
</template>

<style scoped>
.node-actions { display: inline-flex; flex: none; gap: 3px; }
button { display: grid; place-items: center; width: 28px; height: 28px; padding: 0; border: 1px solid transparent; border-radius: 7px; background: transparent; color: #526662; cursor: pointer; }
button svg { width: 14px; height: 14px; }
button:disabled { opacity: .32; cursor: default; }
button:hover:not(:disabled) { background: var(--accent-soft); color: var(--accent); }
button.remove:hover:not(:disabled) { background: #fff1f2; color: #be123c; }
button:focus-visible { outline: 2px solid var(--accent); outline-offset: 1px; }
</style>
