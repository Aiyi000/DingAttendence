import test from 'node:test'
import assert from 'node:assert/strict'
import { insertEmployee } from '../src/scheduling/employeeOrder.js'

const employees = [
  { id: 1, deptName: '甲' }, { id: 4, deptName: '乙' },
  { id: 2, deptName: '甲' }, { id: 3, deptName: '甲' },
]
const ids = rows => rows.map(e => e.id)

test('放在目标行上半区或下半区，不挪动其他部门的行', () => {
  assert.deepEqual(ids(insertEmployee(employees, 1, 3, 'before')), [2, 4, 1, 3])
  assert.deepEqual(ids(insertEmployee(employees, 1, 3, 'after')), [2, 4, 3, 1])
  assert.deepEqual(ids(insertEmployee(employees, 3, 1, 'before')), [3, 4, 1, 2])
  assert.deepEqual(ids(employees), [1, 4, 2, 3])
})

test('跨部门、原位和未移动顺序的放置不产生变更', () => {
  assert.equal(insertEmployee(employees, 1, 4, 'after'), employees)
  assert.equal(insertEmployee(employees, 1, 1, 'after'), employees)
  assert.equal(insertEmployee(employees, 1, 2, 'before'), employees)
  assert.equal(insertEmployee(employees, 1, 9, 'before'), employees)
})
