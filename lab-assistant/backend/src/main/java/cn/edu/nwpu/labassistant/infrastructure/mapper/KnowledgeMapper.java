package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.ChunkView;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.DocumentSummary;
import cn.edu.nwpu.labassistant.knowledge.KnowledgeModels.IndexedDocument;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface KnowledgeMapper {

    @Select("""
            SELECT id
            FROM knowledge_document
            WHERE doc_code = #{docCode} AND version = #{version}
            """)
    Long findId(@Param("docCode") String docCode, @Param("version") String version);

    @Select("""
            SELECT index_status
            FROM knowledge_document
            WHERE id = #{id}
            """)
    String findIndexStatus(@Param("id") long id);

    @Insert("""
            INSERT INTO knowledge_document
                (doc_code, version, title, effective_at, applicable_labs, publish_status, index_status, failure_reason)
            VALUES
                (#{docCode}, #{version}, #{title}, #{effectiveAt}, #{applicableLabs}, #{publishStatus}, #{indexStatus}, #{failureReason})
            """)
    void insertDocument(
            @Param("docCode") String docCode,
            @Param("version") String version,
            @Param("title") String title,
            @Param("effectiveAt") LocalDateTime effectiveAt,
            @Param("applicableLabs") String applicableLabs,
            @Param("publishStatus") String publishStatus,
            @Param("indexStatus") String indexStatus,
            @Param("failureReason") String failureReason
    );

    @Update("""
            UPDATE knowledge_document
            SET title = #{title},
                effective_at = #{effectiveAt},
                applicable_labs = #{applicableLabs},
                publish_status = #{publishStatus},
                index_status = #{indexStatus},
                failure_reason = #{failureReason}
            WHERE id = #{id}
            """)
    void updateDocument(
            @Param("id") long id,
            @Param("title") String title,
            @Param("effectiveAt") LocalDateTime effectiveAt,
            @Param("applicableLabs") String applicableLabs,
            @Param("publishStatus") String publishStatus,
            @Param("indexStatus") String indexStatus,
            @Param("failureReason") String failureReason
    );

    @Delete("""
            DELETE FROM knowledge_chunk
            WHERE document_id = #{documentId}
            """)
    void deleteChunks(@Param("documentId") long documentId);

    @Insert("""
            INSERT INTO knowledge_chunk (chunk_code, document_id, seq_no, content, vector_id)
            VALUES (#{chunkCode}, #{documentId}, #{seqNo}, #{content}, #{vectorId})
            """)
    void insertChunk(
            @Param("chunkCode") String chunkCode,
            @Param("documentId") long documentId,
            @Param("seqNo") int seqNo,
            @Param("content") String content,
            @Param("vectorId") String vectorId
    );

    @Select("""
            SELECT id, doc_code, version
            FROM knowledge_document
            WHERE index_status = 'INDEXED'
            """)
    List<IndexedDocument> findIndexedDocuments();

    @Update("""
            UPDATE knowledge_document
            SET publish_status = 'DISABLED',
                index_status = 'PENDING',
                failure_reason = NULL
            WHERE id = #{id}
            """)
    void retireIndexed(@Param("id") long id);

    @Update("""
            UPDATE knowledge_chunk
            SET vector_id = NULL
            WHERE document_id = #{documentId}
            """)
    void clearVectors(@Param("documentId") long documentId);

    @Select("""
            SELECT c.chunk_code
            FROM knowledge_chunk c
            JOIN knowledge_document d ON d.id = c.document_id
            WHERE d.publish_status = 'PUBLISHED'
              AND d.index_status = 'INDEXED'
            ORDER BY c.chunk_code
            """)
    List<String> findServingChunkCodes();

    @Select("""
            SELECT d.title, d.version, c.chunk_code, c.content, d.publish_status, d.index_status
            FROM knowledge_chunk c
            JOIN knowledge_document d ON d.id = c.document_id
            WHERE c.chunk_code = #{chunkCode}
            """)
    ChunkView findChunk(@Param("chunkCode") String chunkCode);

    @Select("""
            SELECT d.doc_code, d.version, d.title, d.publish_status, d.index_status,
                   COUNT(c.id) AS chunk_count
            FROM knowledge_document d
            LEFT JOIN knowledge_chunk c ON c.document_id = d.id
            GROUP BY d.id, d.doc_code, d.version, d.title, d.publish_status, d.index_status
            ORDER BY d.doc_code, d.version
            """)
    List<DocumentSummary> listDocuments();
}
