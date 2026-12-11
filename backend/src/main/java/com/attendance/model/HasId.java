package com.attendance.model;

/** 所有表的主键访问约定（供 Db.save 做 insert / updateById 判断）。 */
public interface HasId {
    Long getId();
}
