import { onBeforeUnmount, shallowRef } from 'vue'

export function useRowDrag(viewport, sameDepartment, onDrop) {
  const sourceId = shallowRef(null)
  const target = shallowRef(null)
  let pointer = null
  let frame = 0

  function start(id, event) {
    if (!event.isPrimary || event.button !== 0 || pointer) return
    const handle = event.currentTarget
    handle.setPointerCapture(event.pointerId)
    pointer = { id, handle, pointerId: event.pointerId, startX: event.clientX, startY: event.clientY, x: event.clientX, y: event.clientY }
  }

  function hit() {
    const row = document.elementFromPoint(pointer.x, pointer.y)?.closest('tr[data-employee-id]')
    if (!row || !viewport.value.contains(row)) return null
    const id = Number(row.dataset.employeeId)
    if (id === pointer.id) return null
    const box = row.getBoundingClientRect()
    return { id, edge: pointer.y < box.top + box.height / 2 ? 'before' : 'after', allowed: sameDepartment(pointer.id, id) }
  }

  function updateTarget() {
    const next = hit()
    const previous = target.value
    if (next?.id !== previous?.id || next?.edge !== previous?.edge || next?.allowed !== previous?.allowed) target.value = next
  }

  function scrollFrame() {
    const el = viewport.value
    const { left, right, top, bottom } = el.getBoundingClientRect()
    const edge = 44
    const before = el.scrollTop
    if (pointer.x >= left && pointer.x <= right && pointer.y >= top && pointer.y <= bottom) {
      if (pointer.y < top + edge) el.scrollTop -= Math.ceil((top + edge - pointer.y) / 3)
      else if (pointer.y > bottom - edge) el.scrollTop += Math.ceil((pointer.y - bottom + edge) / 3)
    }
    updateTarget()
    frame = el.scrollTop !== before ? requestAnimationFrame(scrollFrame) : 0
  }

  function move(event) {
    if (pointer?.pointerId !== event.pointerId) return
    Object.assign(pointer, { x: event.clientX, y: event.clientY })
    if (sourceId.value === null && Math.hypot(pointer.x - pointer.startX, pointer.y - pointer.startY) >= 5) sourceId.value = pointer.id
    if (sourceId.value !== null && frame === 0) frame = requestAnimationFrame(scrollFrame)
  }

  function cancel() {
    if (!pointer) return false
    const { handle, pointerId } = pointer
    pointer = null
    if (handle.hasPointerCapture(pointerId)) handle.releasePointerCapture(pointerId)
    cancelAnimationFrame(frame)
    frame = 0
    sourceId.value = null
    target.value = null
    return true
  }

  function finish(event) {
    if (pointer?.pointerId !== event.pointerId) return
    const fromId = sourceId.value
    Object.assign(pointer, { x: event.clientX, y: event.clientY })
    const drop = fromId === null ? null : hit()
    cancel()
    if (drop) onDrop(fromId, drop)
  }

  onBeforeUnmount(cancel)
  return { sourceId, target, start, move, finish, cancel }
}
