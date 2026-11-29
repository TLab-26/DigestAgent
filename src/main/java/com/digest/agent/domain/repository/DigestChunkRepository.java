package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.DigestChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DigestChunkRepository extends JpaRepository<DigestChunk, Long>, DigestChunkSearch {

    @Query("select c.chunkIndex from DigestChunk c where c.digest.id = :digestId and c.user.id = :userId")
    List<Integer> findChunkIndices(Long digestId, Long userId);

    @Modifying
    @Query(value = """
            INSERT INTO digest_chunks (digest_id, user_id, chunk_index, chunk_text, embedding)
            SELECT :digestId, :userId, fragment.idx, fragment.body, CAST(fragment.vec AS vector)
            FROM unnest(CAST(:indices AS integer[]), CAST(:texts AS text[]), CAST(:vectors AS text[]))
                 AS fragment(idx, body, vec)
            ON CONFLICT (digest_id, chunk_index) DO NOTHING
            """, nativeQuery = true)
    void insertBatch(Long digestId, Long userId, Integer[] indices, String[] texts, String[] vectors);

    @Query(value = """
            SELECT :expected > 0 AND count(*) = :expected AND min(chunk_index) = 0 AND max(chunk_index) = :expected - 1
            FROM digest_chunks WHERE digest_id = :digestId AND user_id = :userId
            """, nativeQuery = true)
    boolean hasCompleteIndex(Long digestId, Long userId, int expected);

    @Modifying
    @Query("delete from DigestChunk c where c.digest.id = :digestId")
    void deleteByDigestId(Long digestId);
}
