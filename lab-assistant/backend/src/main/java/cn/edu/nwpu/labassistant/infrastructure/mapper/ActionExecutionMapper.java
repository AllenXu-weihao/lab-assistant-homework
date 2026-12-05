package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.booking.BookingRows.ActionRow;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ActionExecutionMapper {

    @Select("""
            SELECT id, action_id, user_id, action_type, status, business_no, result_summary
            FROM action_execution
            WHERE action_id = #{actionId}
            """)
    ActionRow findByActionId(@Param("actionId") String actionId);

    @Insert("""
            INSERT INTO action_execution (action_id, user_id, action_type, status, business_no, result_summary)
            VALUES (#{actionId}, #{userId}, #{actionType}, #{status}, #{businessNo}, #{resultSummary})
            """)
    int insert(@Param("actionId") String actionId,
                @Param("userId") long userId,
                @Param("actionType") String actionType,
                @Param("status") String status,
                @Param("businessNo") String businessNo,
                @Param("resultSummary") String resultSummary);
}
