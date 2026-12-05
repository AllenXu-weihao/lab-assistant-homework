package cn.edu.nwpu.labassistant.agentchat;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class ChatTurnService {

    static final String NO_MODEL_SENTENCE = "当前未接入对话模型。";

    private final ChatRateLimiter rateLimiter;
    private final ChatSessionStore sessionStore;
    private final LocalOrchestrator orchestrator;
    private final ModelChat modelChat;

    public ChatTurnService(
            ChatRateLimiter rateLimiter,
            ChatSessionStore sessionStore,
            LocalOrchestrator orchestrator,
            ModelChat modelChat
    ) {
        this.rateLimiter = rateLimiter;
        this.sessionStore = sessionStore;
        this.orchestrator = orchestrator;
        this.modelChat = modelChat;
    }

    public ChatResponse handle(CurrentUser user, ChatRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw new ChatProblems.BadChatRequestException("消息不能为空");
        }
        String message = request.message().trim();
        if (message.length() > 4000) {
            throw new ChatProblems.BadChatRequestException("消息过长");
        }
        String sessionId = request.sessionId();
        if (sessionId == null || sessionId.isBlank()) {
            sessionId = UUID.randomUUID().toString();
        } else if (!sessionId.matches("[A-Za-z0-9_\\-]{1,64}")) {
            throw new ChatProblems.BadChatRequestException("sessionId 不合法");
        }
        rateLimiter.consume(user.id());
        ChatMemory memory = sessionStore.load(user.id(), sessionId);
        String requestId = UUID.randomUUID().toString();
        String reply;
        ChatResponse.Draft draft = null;
        List<ChatResponse.Citation> citations = List.of();
        if (!modelConnected()) {
            LocalOrchestrator.Outcome outcome = orchestrator.run(user, message, memory, requestId, sessionId);
            reply = outcome.reply() == null ? "" : outcome.reply();
            if (!reply.contains(NO_MODEL_SENTENCE)) {
                reply = reply + NO_MODEL_SENTENCE;
            }
            draft = outcome.draft();
        } else {
            String blocked = modelChat.blockedReason();
            if (blocked != null) {
                reply = blocked;
            } else {
                ModelChat.Answer answer = modelChat.answer(user, message, memory, requestId, sessionId);
                reply = answer.reply() == null ? "" : answer.reply();
                draft = answer.draft();
                citations = answer.citations();
            }
        }
        memory.appendTurn("user", message);
        memory.appendTurn("assistant", reply);
        sessionStore.save(user.id(), sessionId, memory);
        return new ChatResponse(sessionId, reply, draft, citations, requestId);
    }

    static boolean modelConnected() {
        String key = System.getenv("OPENAI_COMPAT_API_KEY");
        return key != null && !key.isBlank();
    }
}
