package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.booking.BookingRows.TicketInsert;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface RepairMapper {

    @Insert("""
            INSERT INTO repair_ticket (ticket_no, user_id, lab_id, description, status)
            VALUES (#{ticketNo}, #{userId}, #{labId}, #{description}, 'SUBMITTED')
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id", keyColumn = "id")
    int insert(TicketInsert row);

    @Update("""
            UPDATE repair_ticket
            SET ticket_no = #{ticketNo}
            WHERE id = #{id}
            """)
    int updateNo(@Param("id") long id, @Param("ticketNo") String ticketNo);
}
