package cn.edu.nwpu.labassistant.agentchat;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatRequest(String message, String sessionId) {
}
