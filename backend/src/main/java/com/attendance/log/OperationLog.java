package com.attendance.log;

import java.lang.annotation.*;

/**
 * 操作日志注解：标在 Controller（或 Service）方法上，成功返回后由
 * OperationLogAspect 写一条操作日志。失败（抛异常）不记。
 *
 * 模板语法（detail / targetIdExpr / deptExpr 通用）：
 * - {0}、{1}：第 N 个方法参数（仅 String/Number/Boolean 直接取值）；
 * - {0.name}、{return.deptName}：参数或返回值的 bean 属性（按 getter/字段反射取值）；
 * - {return}：返回值本身（String/Number/Boolean 时）。
 * deptExpr 为空时：先按 targetType+targetId 查目标归属部门，
 * 查不到则用操作人自己的部门（部门负责人操作本部门数据时正好是其部门），
 * 管理员/人事操作全局数据时留空（全局日志，仅 ADMIN/HR 可见）。
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OperationLog {
    /** 模块：登录/排班/班次/审批/假期余额/权限管理/人员/钉钉同步/系统 */
    String module();

    /** 动作：登录/保存月度排班/新建班次/审批通过/扣减余额…… */
    String action();

    /** 人可读的描述模板，可空（为空时用 action）。 */
    String detail() default "";

    /** 目标类型：EMPLOYEE / SHIFT / APPROVAL / USER / GROUP……可空。 */
    String targetType() default "";

    /** 目标 id 表达式，如 "0.id"、"return.id"、"0"（第 0 个参数本身是 id）。 */
    String targetIdExpr() default "";

    /** 归属部门表达式，如 "0.department"、"return.deptName"。 */
    String deptExpr() default "";
}
