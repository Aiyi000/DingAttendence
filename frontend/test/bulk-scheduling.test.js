import test from 'node:test'
import assert from 'node:assert/strict'
import { previewBatch, weekPairs } from '../src/scheduling/bulkScheduling.js'

test('预览区分覆盖范围与实际改动，休息用 null 表示', () => {
  const planned = [
    { employeeId: 4, date: '2026-12-08', shiftId: 7 },
    { employeeId: 5, date: '2026-12-07', shiftId: null },
    { employeeId: 5, date: '2026-12-08', shiftId: null },
  ]
  const current = { 4: { '2026-12-08': 7 }, 5: { '2026-12-07': 3 } }
  const preview = previewBatch(planned, (id, date) => current[id]?.[date] ?? null)
  assert.deepEqual(preview, { employeeCount: 2, cellCount: 3, from: '2026-12-07', to: '2026-12-08', changes: [planned[1]] })
})

test('复制周仅使用已加载日期，允许月末目标周只到本月底', () => {
  const days = Array.from({ length: 31 }, (_, i) => `2026-12-${String(i + 1).padStart(2, '0')}`)
  assert.deepEqual(weekPairs(days, '2026-12-07'), [])
  assert.deepEqual(weekPairs(days, '2026-12-29'), [])
  const pairs = weekPairs(days, '2026-12-28')
  assert.equal(pairs.length, 4)
  assert.deepEqual(pairs[0], { from: '2026-12-21', to: '2026-12-28' })
  assert.deepEqual(pairs.at(-1), { from: '2026-12-24', to: '2026-12-31' })
})
