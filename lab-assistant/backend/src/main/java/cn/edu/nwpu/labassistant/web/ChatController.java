package cn.edu.nwpu.labassistant.web;

import cn.edu.nwpu.labassistant.agentchat.ChatProblems;
import cn.edu.nwpu.labassistant.agentchat.ChatRequest;
import cn.edu.nwpu.labassistant.agentchat.ChatTurnService;
import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.auth.CurrentUserHolder;
import cn.edu.nwpu.labassistant.auth.SessionFilter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class ChatController {

    private final ChatTurnService chatTurnService;

    public ChatController(ChatTurnService chatTurnService) {
        this.chatTurnService = chatTurnService;
    }

    @PostMapping("/chat")
    public ResponseEntity<?> chat(@RequestBody(required = false) ChatRequest request) {
        CurrentUser user = CurrentUserHolder.get();
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                    "code", "UNAUTHENTICATED",
                    "message", SessionFilter.NO_SESSION_MESSAGE
            ));
        }
        try {
            return ResponseEntity.ok(chatTurnService.handle(user, request));
        } catch (ChatProblems.RateLimitedException ex) {
            return ResponseEntity.status(429).body(Map.of("code", "RATE_LIMITED"));
        } catch (ChatProblems.ChatUnavailableException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("code", "UNAVAILABLE"));
        } catch (ChatProblems.BadChatRequestException ex) {
            String message = ex.getMessage() == null ? "请求不正确" : ex.getMessage();
            return ResponseEntity.badRequest().body(Map.of("code", "BAD_REQUEST", "message", message));
        }
    }
}
