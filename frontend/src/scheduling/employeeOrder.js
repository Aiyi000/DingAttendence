// Reorder within the department without moving other departments' rows.
export function insertEmployee(rows, fromId, targetId, edge) {
  if (fromId === targetId) return rows
  const employee = rows.find(row => row.id === fromId)
  const target = rows.find(row => row.id === targetId)
  if (!employee || !target || employee.deptName !== target.deptName) return rows
  const department = rows.filter(row => row.deptName === employee.deptName && row !== employee)
  department.splice(department.indexOf(target) + (edge === 'after' ? 1 : 0), 0, employee)
  let index = 0
  const reordered = rows.map(row => row.deptName === employee.deptName ? department[index++] : row)
  return reordered.every((row, i) => row === rows[i]) ? rows : reordered
}
