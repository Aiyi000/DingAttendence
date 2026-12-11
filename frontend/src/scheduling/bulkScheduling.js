export function previewBatch(cells, getShift) {
  const dates = cells.map(cell => cell.date).sort()
  return {
    employeeCount: new Set(cells.map(cell => cell.employeeId)).size,
    cellCount: cells.length,
    from: dates[0],
    to: dates.at(-1),
    changes: cells.filter(cell => getShift(cell.employeeId, cell.date) !== cell.shiftId),
  }
}

export function weekPairs(days, monday) {
  const first = days.indexOf(monday)
  if (first < 7 || new Date(`${monday}T00:00:00`).getDay() !== 1) return []
  return days.slice(first, first + 7).map((to, i) => ({ from: days[first + i - 7], to }))
}
