package cn.edu.nwpu.labassistant.infrastructure.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AgentTraceMapper {

    @Insert("""
            INSERT INTO agent_trace
                (request_id, session_id, user_id, tool_name, masked_args, result_summary, elapsed_ms, error_code)
            VALUES
                (#{requestId}, #{sessionId}, #{userId}, #{toolName},
                 #{maskedArgs, jdbcType=VARCHAR}, #{resultSummary, jdbcType=VARCHAR},
                 #{elapsedMs}, #{errorCode, jdbcType=VARCHAR})
            """)
    void insert(
            @Param("requestId") String requestId,
            @Param("sessionId") String sessionId,
            @Param("userId") long userId,
            @Param("toolName") String toolName,
            @Param("maskedArgs") String maskedArgs,
            @Param("resultSummary") String resultSummary,
            @Param("elapsedMs") int elapsedMs,
            @Param("errorCode") String errorCode
    );
}
