package cn.edu.nwpu.labassistant.web;

import cn.edu.nwpu.labassistant.auth.CurrentUser;
import cn.edu.nwpu.labassistant.auth.CurrentUserHolder;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeExceptions;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeIndexService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class KnowledgeController {

    private final KnowledgeIndexService knowledgeIndexService;

    public KnowledgeController(KnowledgeIndexService knowledgeIndexService) {
        this.knowledgeIndexService = knowledgeIndexService;
    }

    @PostMapping("/api/admin/knowledge/reindex")
    public ResponseEntity<?> reindex() {
        CurrentUser user = CurrentUserHolder.get();
        if (user == null || !"ADMIN".equals(user.role())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", "FORBIDDEN"));
        }
        try {
            return ResponseEntity.ok(knowledgeIndexService.reindex());
        } catch (KnowledgeExceptions.Rejected rejected) {
            String message = rejected.getMessage() == null ? "重建被拒绝" : rejected.getMessage();
            return ResponseEntity.badRequest().body(Map.of("code", "REINDEX_REJECTED", "message", message));
        } catch (RuntimeException ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                    "code", "REINDEX_FAILED",
                    "message", knowledgeIndexService.sanitize(ex.getMessage())
            ));
        }
    }

    @GetMapping("/api/admin/knowledge/documents")
    public ResponseEntity<?> documents() {
        if (!admin()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", "FORBIDDEN"));
        }
        return ResponseEntity.ok(knowledgeIndexService.documents());
    }

    @GetMapping("/api/admin/knowledge/search")
    public ResponseEntity<?> inspect(
            @RequestParam("q") String q,
            @RequestParam(value = "k", defaultValue = "5") int k) {
        if (!admin()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", "FORBIDDEN"));
        }
        if (k < 4 || k > 6) {
            return ResponseEntity.badRequest().body(Map.of("code", "INVALID_ARGUMENT", "message", "k 只能是 4、5 或 6"));
        }
        try {
            return ResponseEntity.ok(knowledgeIndexService.inspect(q, k, false));
        } catch (KnowledgeExceptions.Unavailable unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "code", "KNOWLEDGE_UNAVAILABLE",
                    "message", "知识服务暂不可用"
            ));
        }
    }

    @GetMapping("/api/knowledge/search")
    public ResponseEntity<?> search(@RequestParam("q") String q) {
        try {
            return ResponseEntity.ok(knowledgeIndexService.search(q));
        } catch (KnowledgeExceptions.Unavailable unavailable) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of(
                    "code", "KNOWLEDGE_UNAVAILABLE",
                    "message", "知识服务暂不可用"
            ));
        }
    }

    private static boolean admin() {
        CurrentUser user = CurrentUserHolder.get();
        return user != null && "ADMIN".equals(user.role());
    }
}
