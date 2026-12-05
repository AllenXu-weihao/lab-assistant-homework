package cn.edu.nwpu.labassistant.knowledge;

import cn.edu.nwpu.labassistant.infrastructure.mapper.KnowledgeMapper;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeExceptions.Unavailable;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.ChunkView;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.IndexedDocument;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.ParsedNote;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.PreparedNote;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.ReindexResult;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.DocumentSummary;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.ScoredHit;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.SearchHit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

@Service
public class KnowledgeIndexService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexService.class);

    static final String MISSING_KEY_REASON = "缺少嵌入密钥";
    private static final String KEY_ENV = "OPENAI_COMPAT_API_KEY";
    private static final String BASE_ENV = "OPENAI_COMPAT_BASE_URL";
    private static final String MODEL_ENV = "OPENAI_COMPAT_EMBED_MODEL";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int EMBED_BATCH = 6;
    private static final int TOP_K = 5;

    private final KnowledgeMapper knowledgeMapper;
    private final TransactionTemplate transactionTemplate;
    private final Path knowledgeDir;
    private final Path vectorFile;
    private final ReentrantLock reindexLock = new ReentrantLock();
    private final ReentrantLock switchLock = new ReentrantLock();
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private volatile SimpleVectorStore active;
    private volatile long activeStamp = Long.MIN_VALUE;
    private volatile String activeModel = "";

    public KnowledgeIndexService(
            KnowledgeMapper knowledgeMapper,
            PlatformTransactionManager transactionManager,
            @Value("${lab.knowledge-dir}") String knowledgeDir,
            @Value("${lab.vector-store}") String vectorStore
    ) {
        this.knowledgeMapper = knowledgeMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.knowledgeDir = Path.of(knowledgeDir);
        this.vectorFile = Path.of(vectorStore);
    }

    public ReindexResult reindex() {
        reindexLock.lock();
        try {
            return doReindex();
        } finally {
            reindexLock.unlock();
        }
    }

    public List<DocumentSummary> documents() {
        return knowledgeMapper.listDocuments();
    }

    public List<SearchHit> search(String query) {
        return inspect(query, TOP_K, true).stream()
                .map(hit -> new SearchHit(hit.title(), hit.version(), hit.chunkCode(), hit.excerpt()))
                .toList();
    }

    public List<ScoredHit> inspect(String query, int topK, boolean applyThreshold) {
        int k = Math.min(6, Math.max(4, topK));
        switchLock.lock();
        try {
            StoreSnapshot snapshot = readSnapshot();
            if (!snapshot.consistent()) {
                throw new Unavailable();
            }
            if (query == null || query.isBlank()) {
                return List.of();
            }
            OpenAiEmbeddingModel model = embeddingModel();
            if (model == null) {
                throw new Unavailable();
            }
            SimpleVectorStore store = storeFor(model, snapshot.dimension());
            List<Document> found;
            try {
                found = store.similaritySearch(SearchRequest.builder()
                        .query(query)
                        .topK(k)
                        .similarityThreshold(SearchRequest.SIMILARITY_THRESHOLD_ACCEPT_ALL)
                        .build());
            } catch (RuntimeException ex) {
                log.warn("知识检索嵌入失败: {}", sanitize(ex.getMessage()));
                throw new Unavailable();
            }
            double floor = applyThreshold ? minScore() : Double.NEGATIVE_INFINITY;
            List<ScoredHit> hits = new ArrayList<>();
            for (Document document : found) {
                if (hits.size() >= k) {
                    break;
                }
                double score = document.getScore() == null ? 0 : document.getScore();
                if (score < floor) {
                    continue;
                }
                ChunkView chunk = knowledgeMapper.findChunk(document.getId());
                if (chunk == null
                        || !"PUBLISHED".equals(chunk.publishStatus())
                        || !"INDEXED".equals(chunk.indexStatus())
                        || chunk.content() == null
                        || chunk.content().isEmpty()) {
                    throw new Unavailable();
                }
                hits.add(new ScoredHit(chunk.title(), chunk.version(), chunk.chunkCode(), chunk.content(), score));
            }
            return hits;
        } catch (Unavailable unavailable) {
            throw unavailable;
        } catch (RuntimeException ex) {
            log.warn("知识检索失败: {}", sanitize(ex.getMessage()));
            throw new Unavailable();
        } finally {
            switchLock.unlock();
        }
    }

    private static double minScore() {
        String raw = System.getenv("LAB_MIN_SCORE");
        if (raw == null || raw.isBlank()) {
            return -1.0;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException ex) {
            return -1.0;
        }
    }

    public String sanitize(String message) {
        String cleaned = message == null ? "" : message;
        String key = System.getenv(KEY_ENV);
        if (key != null && !key.isBlank()) {
            cleaned = cleaned.replace(key, "***");
        }
        cleaned = cleaned.replaceAll("(?i)(api[_-]?key\\s*[=:]\\s*)\\S+", "$1***");
        cleaned = cleaned.replaceAll("(?i)bearer\\s+[A-Za-z0-9\\-._~+/]+=*", "bearer ***");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) {
            cleaned = "嵌入失败";
        }
        if (cleaned.length() > 500) {
            cleaned = cleaned.substring(0, 500);
            if (Character.isHighSurrogate(cleaned.charAt(cleaned.length() - 1))) {
                cleaned = cleaned.substring(0, cleaned.length() - 1);
            }
        }
        return cleaned;
    }

    private ReindexResult doReindex() {
        List<ParsedNote> notes = ObsidianNoteReader.readAll(knowledgeDir);
        LocalDateTime now = LocalDateTime.now(SHANGHAI);
        List<PreparedNote> prepared = new ArrayList<>();
        boolean needsEmbedding = false;
        int chunkCount = 0;
        for (ParsedNote note : notes) {
            List<String> chunks = P1Chunker.chunk(note.body());
            boolean indexable = "PUBLISHED".equals(note.publishStatus()) && !note.effectiveAt().isAfter(now);
            if (indexable && !chunks.isEmpty()) {
                needsEmbedding = true;
            }
            chunkCount += chunks.size();
            prepared.add(new PreparedNote(note, chunks, indexable));
        }

        if (needsEmbedding) {
            String credentialProblem = credentialProblem();
            if (credentialProblem != null) {
                persist(prepared, credentialProblem, false, false);
                dropActive();
                log.warn("知识库未建立向量索引: {}", credentialProblem);
                return new ReindexResult("FAILED", notes.size(), 0, chunkCount, credentialProblem);
            }
            Path building = buildingFile();
            try {
                writeBuilding(prepared, building);
                verifyBuilding(building, prepared);
            } catch (RuntimeException ex) {
                deleteQuietly(building);
                String reason = sanitize("嵌入或核对失败：" + ex.getMessage());
                persist(prepared, reason, true, false);
                log.warn("知识库候选索引作废: {}", reason);
                return new ReindexResult("FAILED", notes.size(), 0, chunkCount, reason);
            }

            switchLock.lock();
            try {
                try {
                    persist(prepared, null, false, true);
                } catch (RuntimeException ex) {
                    deleteQuietly(building);
                    throw ex;
                }
                try {
                    replaceFile(building, vectorFile);
                    dropActive();
                } catch (IOException ex) {
                    deleteQuietly(building);
                    dropActive();
                    String reason = sanitize("向量文件替换失败");
                    log.warn(reason);
                    return new ReindexResult("FAILED", notes.size(), 0, chunkCount, reason);
                }
            } finally {
                switchLock.unlock();
            }
            int indexed = (int) prepared.stream().filter(PreparedNote::indexable).count();
            log.info("知识库索引已切换，文档 {} 篇，分块 {} 条", notes.size(), chunkCount);
            return new ReindexResult("INDEXED", notes.size(), indexed, chunkCount, null);
        }

        switchLock.lock();
        try {
            Path building = buildingFile();
            try {
                writeEmpty(building);
                verifyBuilding(building, prepared);
                persist(prepared, null, false, true);
                replaceFile(building, vectorFile);
                dropActive();
            } catch (RuntimeException | IOException ex) {
                deleteQuietly(building);
                String reason = sanitize(ex.getMessage());
                log.warn("知识库空索引切换失败: {}", reason);
                return new ReindexResult("FAILED", notes.size(), 0, chunkCount, reason);
            }
        } finally {
            switchLock.unlock();
        }
        log.info("知识库索引已切换，当前没有需要嵌入的分块");
        return new ReindexResult("INDEXED", notes.size(), 0, chunkCount, null);
    }

    private void writeBuilding(List<PreparedNote> prepared, Path building) {
        String modelName = env(MODEL_ENV);
        OpenAiEmbeddingModel model = embeddingModel();
        if (model == null) {
            throw new IllegalStateException(MISSING_KEY_REASON);
        }
        List<String> texts = new ArrayList<>();
        for (PreparedNote note : prepared) {
            if (note.indexable()) {
                texts.addAll(note.chunks());
            }
        }
        Map<String, float[]> vectors = embedInBatches(model, texts);
        int dimension = vectors.values().iterator().next().length;
        for (float[] vector : vectors.values()) {
            if (vector.length != dimension) {
                throw new IllegalStateException("嵌入维数不一致");
            }
        }
        EmbeddingModel cached = new CachedEmbeddingModel(model, vectors, dimension);
        SimpleVectorStore store = SimpleVectorStore.builder(cached).build();
        List<Document> documents = new ArrayList<>();
        for (PreparedNote note : prepared) {
            if (!note.indexable()) {
                continue;
            }
            ParsedNote source = note.note();
            int seq = 1;
            for (String content : note.chunks()) {
                String chunkCode = P1Chunker.chunkCode(source.docCode(), source.version(), seq++);
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("chunkCode", chunkCode);
                metadata.put("docCode", source.docCode());
                metadata.put("version", source.version());
                metadata.put("embedModel", modelName);
                metadata.put("profile", P1Chunker.PROFILE);
                metadata.put("dimension", dimension);
                documents.add(Document.builder().id(chunkCode).text(content).metadata(metadata).build());
            }
        }
        store.add(documents);
        try {
            Path parent = building.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            store.save(building.toFile());
        } catch (IOException ex) {
            throw new IllegalStateException("无法写入候选向量文件");
        }
    }

    private void writeEmpty(Path building) {
        try {
            Path parent = building.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(building, "{}\n", StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("无法写入候选向量文件");
        }
    }

    private Map<String, float[]> embedInBatches(OpenAiEmbeddingModel model, List<String> texts) {
        Map<String, float[]> vectors = new HashMap<>();
        List<String> unique = texts.stream().distinct().toList();
        for (int offset = 0; offset < unique.size(); offset += EMBED_BATCH) {
            List<String> batch = unique.subList(offset, Math.min(offset + EMBED_BATCH, unique.size()));
            EmbeddingResponse response = model.call(new EmbeddingRequest(batch, model.getOptions()));
            float[][] slots = new float[batch.size()][];
            for (Embedding embedding : response.getResults()) {
                Integer index = embedding.getIndex();
                float[] output = embedding.getOutput();
                if (index == null || index < 0 || index >= batch.size() || output == null || output.length == 0) {
                    throw new IllegalStateException("嵌入结果不完整");
                }
                slots[index] = output;
            }
            for (int i = 0; i < batch.size(); i++) {
                if (slots[i] == null) {
                    throw new IllegalStateException("嵌入结果缺少条目");
                }
                vectors.put(batch.get(i), slots[i]);
            }
        }
        if (vectors.isEmpty()) {
            throw new IllegalStateException("嵌入结果为空");
        }
        return vectors;
    }

    private void verifyBuilding(Path building, List<PreparedNote> prepared) {
        Map<String, Map<String, Object>> stored = readVectors(building);
        if (stored == null) {
            throw new IllegalStateException("候选向量文件无法读取");
        }
        Set<String> expected = new HashSet<>();
        for (PreparedNote note : prepared) {
            if (!note.indexable()) {
                continue;
            }
            int seq = 1;
            for (int i = 0; i < note.chunks().size(); i++) {
                expected.add(P1Chunker.chunkCode(note.note().docCode(), note.note().version(), seq++));
            }
        }
        if (!stored.keySet().equals(expected)) {
            throw new IllegalStateException("候选向量与分块编号不一致");
        }
        String modelName = env(MODEL_ENV);
        Integer dimension = null;
        for (Map.Entry<String, Map<String, Object>> entry : stored.entrySet()) {
            Map<String, Object> body = entry.getValue();
            Object metadataValue = body.get("metadata");
            Object embeddingValue = body.get("embedding");
            if (!(metadataValue instanceof Map<?, ?> metadata) || !(embeddingValue instanceof List<?> embedding)) {
                throw new IllegalStateException("候选向量缺少元数据或向量");
            }
            if (embedding.isEmpty()) {
                throw new IllegalStateException("候选向量为空");
            }
            if (dimension == null) {
                dimension = embedding.size();
            } else if (dimension != embedding.size()) {
                throw new IllegalStateException("候选向量维数不一致");
            }
            if (!P1Chunker.PROFILE.equals(metadata.get("profile"))) {
                throw new IllegalStateException("候选向量参数组不是 P1");
            }
            if (!entry.getKey().equals(metadata.get("chunkCode"))) {
                throw new IllegalStateException("候选向量分块编号不一致");
            }
            Object declared = metadata.get("dimension");
            if (!(declared instanceof Number number) || number.intValue() != dimension) {
                throw new IllegalStateException("候选向量维数与元数据不一致");
            }
            if (!modelName.isEmpty() && !modelName.equals(metadata.get("embedModel"))) {
                throw new IllegalStateException("候选向量模型与 OPENAI_COMPAT_EMBED_MODEL 不一致");
            }
        }
    }

    private int persist(List<PreparedNote> notes, String indexableFailure, boolean keepExistingIndexed, boolean retireStale) {
        String reason = indexableFailure == null ? null : sanitize(indexableFailure);
        Integer stored = transactionTemplate.execute(status -> {
            Set<String> indexedKeys = new HashSet<>();
            int written = 0;
            for (PreparedNote prepared : notes) {
                ParsedNote note = prepared.note();
                Long existingId = knowledgeMapper.findId(note.docCode(), note.version());
                boolean alreadyIndexed = existingId != null
                        && "INDEXED".equals(knowledgeMapper.findIndexStatus(existingId));
                if (alreadyIndexed && keepExistingIndexed) {
                    continue;
                }
                String indexStatus = "PENDING";
                String failureReason = null;
                boolean vectors = false;
                if (prepared.indexable()) {
                    if (reason != null) {
                        indexStatus = "FAILED";
                        failureReason = reason;
                    } else {
                        indexStatus = "INDEXED";
                        vectors = true;
                        indexedKeys.add(note.docCode() + "\0" + note.version());
                    }
                }
                long documentId;
                if (existingId == null) {
                    knowledgeMapper.insertDocument(
                            note.docCode(),
                            note.version(),
                            note.title(),
                            note.effectiveAt(),
                            note.applicableLabs(),
                            note.publishStatus(),
                            indexStatus,
                            failureReason
                    );
                    Long created = knowledgeMapper.findId(note.docCode(), note.version());
                    if (created == null) {
                        throw new IllegalStateException("文档写入后未能读回");
                    }
                    documentId = created;
                } else {
                    documentId = existingId;
                    knowledgeMapper.updateDocument(
                            documentId,
                            note.title(),
                            note.effectiveAt(),
                            note.applicableLabs(),
                            note.publishStatus(),
                            indexStatus,
                            failureReason
                    );
                    knowledgeMapper.deleteChunks(documentId);
                }
                int seq = 1;
                for (String content : prepared.chunks()) {
                    String chunkCode = P1Chunker.chunkCode(note.docCode(), note.version(), seq);
                    knowledgeMapper.insertChunk(
                            chunkCode,
                            documentId,
                            seq,
                            content,
                            vectors ? chunkCode : null
                    );
                    seq++;
                    written++;
                }
            }
            if (retireStale) {
                for (IndexedDocument existing : knowledgeMapper.findIndexedDocuments()) {
                    String key = existing.docCode() + "\0" + existing.version();
                    if (!indexedKeys.contains(key)) {
                        knowledgeMapper.retireIndexed(existing.id());
                        knowledgeMapper.clearVectors(existing.id());
                    }
                }
            }
            return written;
        });
        return stored == null ? 0 : stored;
    }

    private SimpleVectorStore storeFor(OpenAiEmbeddingModel model, int dimension) {
        long stamp = lastModified(vectorFile);
        String modelName = env(MODEL_ENV);
        SimpleVectorStore current = active;
        if (current != null && activeStamp == stamp && modelName.equals(activeModel)) {
            return current;
        }
        SimpleVectorStore loaded = SimpleVectorStore.builder(new FixedDimensionModel(model, dimension)).build();
        loaded.load(vectorFile.toFile());
        active = loaded;
        activeStamp = stamp;
        activeModel = modelName;
        return loaded;
    }

    private StoreSnapshot readSnapshot() {
        if (!Files.isRegularFile(vectorFile)) {
            return StoreSnapshot.inconsistent();
        }
        Map<String, Map<String, Object>> stored = readVectors(vectorFile);
        if (stored == null) {
            return StoreSnapshot.inconsistent();
        }
        List<String> serving;
        try {
            serving = knowledgeMapper.findServingChunkCodes();
        } catch (RuntimeException ex) {
            log.warn("读取知识库索引状态失败");
            return StoreSnapshot.inconsistent();
        }
        if (!stored.keySet().equals(new HashSet<>(serving))) {
            return StoreSnapshot.inconsistent();
        }
        if (stored.isEmpty()) {
            return new StoreSnapshot(true, 1);
        }
        String modelName = env(MODEL_ENV);
        if (modelName.isEmpty()) {
            return StoreSnapshot.inconsistent();
        }
        Integer dimension = null;
        for (Map.Entry<String, Map<String, Object>> entry : stored.entrySet()) {
            Object metadataValue = entry.getValue().get("metadata");
            Object embeddingValue = entry.getValue().get("embedding");
            if (!(metadataValue instanceof Map<?, ?> metadata) || !(embeddingValue instanceof List<?> embedding)) {
                return StoreSnapshot.inconsistent();
            }
            if (embedding.isEmpty() || !P1Chunker.PROFILE.equals(metadata.get("profile"))) {
                return StoreSnapshot.inconsistent();
            }
            if (!modelName.equals(metadata.get("embedModel"))) {
                return StoreSnapshot.inconsistent();
            }
            if (dimension == null) {
                dimension = embedding.size();
            } else if (dimension != embedding.size()) {
                return StoreSnapshot.inconsistent();
            }
            Object declared = metadata.get("dimension");
            if (!(declared instanceof Number number) || number.intValue() != dimension) {
                return StoreSnapshot.inconsistent();
            }
        }
        return new StoreSnapshot(true, dimension == null ? 1 : dimension);
    }

    private Map<String, Map<String, Object>> readVectors(Path file) {
        try {
            Map<String, Map<String, Object>> value = jsonMapper.readValue(
                    file.toFile(), new TypeReference<Map<String, Map<String, Object>>>() {
                    });
            return value == null ? Map.of() : value;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private OpenAiEmbeddingModel embeddingModel() {
        String key = env(KEY_ENV);
        String baseUrl = env(BASE_ENV);
        String model = env(MODEL_ENV);
        if (key.isEmpty() || baseUrl.isEmpty() || model.isEmpty()) {
            return null;
        }
        OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                .baseUrl(baseUrl)
                .apiKey(key)
                .model(model)
                .build();
        return OpenAiEmbeddingModel.builder()
                .options(options)
                .metadataMode(org.springframework.ai.document.MetadataMode.NONE)
                .build();
    }

    private String credentialProblem() {
        if (env(KEY_ENV).isEmpty()) {
            return MISSING_KEY_REASON;
        }
        if (env(BASE_ENV).isEmpty()) {
            return "缺少嵌入基地址";
        }
        if (env(MODEL_ENV).isEmpty()) {
            return "缺少嵌入模型名";
        }
        return null;
    }

    private static String env(String name) {
        String value = System.getenv(name);
        return value == null ? "" : value.trim();
    }

    private Path buildingFile() {
        return Path.of(vectorFile.toString() + ".building");
    }

    private void replaceFile(Path building, Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try {
            Files.move(building, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            if (!Files.exists(building)) {
                throw ex;
            }
            Files.move(building, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void dropActive() {
        active = null;
        activeStamp = Long.MIN_VALUE;
        activeModel = "";
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ex) {
            return Long.MIN_VALUE;
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("未能删除候选向量文件");
        }
    }

    private record StoreSnapshot(boolean consistent, int dimension) {
        static StoreSnapshot inconsistent() {
            return new StoreSnapshot(false, 0);
        }
    }

    private static final class CachedEmbeddingModel implements EmbeddingModel {

        private final EmbeddingModel delegate;
        private final Map<String, float[]> cache;
        private final int dimension;

        private CachedEmbeddingModel(EmbeddingModel delegate, Map<String, float[]> cache, int dimension) {
            this.delegate = delegate;
            this.cache = cache;
            this.dimension = dimension;
        }

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<Embedding> results = new ArrayList<>();
            List<String> inputs = request.getInstructions();
            for (int i = 0; i < inputs.size(); i++) {
                results.add(new Embedding(vector(inputs.get(i)), i));
            }
            return new EmbeddingResponse(results);
        }

        @Override
        public float[] embed(Document document) {
            String text = document.getText();
            if (text == null) {
                throw new IllegalArgumentException("分块正文为空");
            }
            return vector(text);
        }

        @Override
        public int dimensions() {
            return dimension;
        }

        private float[] vector(String text) {
            float[] cached = cache.get(text);
            if (cached != null) {
                return cached;
            }
            return delegate.embed(text);
        }
    }

    private static final class FixedDimensionModel implements EmbeddingModel {

        private final EmbeddingModel delegate;
        private final int dimension;

        private FixedDimensionModel(EmbeddingModel delegate, int dimension) {
            this.delegate = delegate;
            this.dimension = dimension;
        }

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            return delegate.call(request);
        }

        @Override
        public float[] embed(Document document) {
            return delegate.embed(document);
        }

        @Override
        public int dimensions() {
            return dimension;
        }
    }

}
