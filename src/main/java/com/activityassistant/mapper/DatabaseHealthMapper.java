// 数据库可用性探测 SQL。

package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface DatabaseHealthMapper {
    @Select("SELECT 1")
    int ping();
}
