package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.booking.BookingRows.LabRow;
import cn.edu.nwpu.labassistant.booking.BookingRows.UserRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface LabQueryMapper {

    @Select("""
            SELECT id, role, training_status
            FROM `user`
            WHERE id = #{id}
            """)
    UserRow findUser(@Param("id") long id);

    @Select("""
            SELECT id, role, training_status
            FROM `user`
            WHERE id = #{id}
            FOR UPDATE
            """)
    UserRow lockUser(@Param("id") long id);

    @Select("""
            SELECT id, lab_code, name, capacity, open_start, open_end, require_training, status
            FROM lab
            WHERE lab_code = #{labCode}
            """)
    LabRow findByCode(@Param("labCode") String labCode);

    @Select("""
            SELECT id, lab_code, name, capacity, open_start, open_end, require_training, status
            FROM lab
            ORDER BY lab_code
            """)
    List<LabRow> findAll();
}
