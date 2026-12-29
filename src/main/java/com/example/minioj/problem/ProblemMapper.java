package com.example.minioj.problem;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ProblemMapper extends BaseMapper<Problem> {

    @Select("SELECT * FROM problems WHERE id = #{id} FOR UPDATE")
    Problem selectByIdForUpdate(@Param("id") long id);
}
