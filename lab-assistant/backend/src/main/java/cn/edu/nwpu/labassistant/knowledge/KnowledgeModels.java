package cn.edu.nwpu.labassistant.knowledge;

import java.time.LocalDateTime;
import java.util.List;

public final class KnowledgeModels {

    private KnowledgeModels() {
    }

    public record SearchHit(String title, String version, String chunkCode, String excerpt) {
    }

    public record ScoredHit(String title, String version, String chunkCode, String excerpt, double score) {
    }

    public record DocumentSummary(
            String docCode,
            String version,
            String title,
            String publishStatus,
            String indexStatus,
            int chunkCount
    ) {
    }

    public record ReindexResult(
            String outcome,
            int documentCount,
            int indexedDocuments,
            int chunkCount,
            String failureReason
    ) {
    }

    public record ParsedNote(
            String path,
            String docCode,
            String version,
            String title,
            LocalDateTime effectiveAt,
            String applicableLabs,
            String publishStatus,
            String body
    ) {
    }

    public record PreparedNote(
            ParsedNote note,
            List<String> chunks,
            boolean indexable
    ) {
    }

    public record IndexedDocument(long id, String docCode, String version) {
    }

    public record ChunkView(
            String title,
            String version,
            String chunkCode,
            String content,
            String publishStatus,
            String indexStatus
    ) {
    }
}
