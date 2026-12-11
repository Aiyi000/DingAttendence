package com.attendance.service;

import com.attendance.model.HasId;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * MyBatis-Plus 下替代 JPA save() 的小工具：id 为空时 insert（自增主键回填），
 * 否则 updateById；update 影响 0 行时（id 在库里不存在）改走 insert。
 */
public final class Db {
    private Db() {}

    public static <T extends HasId> void save(BaseMapper<T> mapper, T entity) {
        if (entity.getId() == null) {
            mapper.insert(entity);
        } else if (mapper.updateById(entity) == 0) {
            mapper.insert(entity);
        }
    }
}
