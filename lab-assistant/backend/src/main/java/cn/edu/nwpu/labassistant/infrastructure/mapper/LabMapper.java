package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.lab.LabSummary;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface LabMapper {

    @Select("""
            SELECT lab_code, name, capacity, equipment_desc, status
            FROM lab
            ORDER BY lab_code
            """)
    List<LabSummary> findAll();
}
