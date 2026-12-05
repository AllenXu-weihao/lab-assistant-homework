package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.infrastructure.mapper.AgentTraceMapper;
import org.springframework.stereotype.Component;

@Component
public class AgentTraceWriter {

    private final AgentTraceMapper agentTraceMapper;

    public AgentTraceWriter(AgentTraceMapper agentTraceMapper) {
        this.agentTraceMapper = agentTraceMapper;
    }

    public void write(
            String requestId,
            String sessionId,
            long userId,
            String toolName,
            String maskedArgs,
            String resultSummary,
            int elapsedMs,
            String errorCode
    ) {
        agentTraceMapper.insert(
                clipRequired(requestId, 64),
                clipRequired(sessionId, 64),
                userId,
                clipRequired(toolName, 64),
                TraceScrubber.clip(maskedArgs, 1000),
                TraceScrubber.clip(resultSummary, 1000),
                Math.max(elapsedMs, 0),
                TraceScrubber.clip(errorCode, 64)
        );
    }

    private static String clipRequired(String value, int max) {
        String clipped = TraceScrubber.clip(value, max);
        return clipped == null || clipped.isBlank() ? "-" : clipped;
    }
}
