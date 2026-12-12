package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.Digest;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface DigestRepository extends JpaRepository<Digest, Long> {

    Optional<Digest> findByIdAndUserId(Long id, Long userId);

    List<Digest> findByUserIdOrderByIdDesc(Long userId, Limit limit);

    List<Digest> findByUserIdAndIdLessThanOrderByIdDesc(Long userId, Long id,
                                                       Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Digest d where d.id = :id and d.user.id = :userId")
    Optional<Digest> findForUpdate(Long id, Long userId);

    @Query(value = """
            SELECT * FROM digests
            WHERE id = :id AND user_id = :userId AND content !~ '^[[:space:]]*$'
            FOR UPDATE
            """, nativeQuery = true)
    Optional<Digest> findIndexableForUpdate(Long id, Long userId);

    @Query("select coalesce(max(d.id), 0) from Digest d")
    long maxDigestId();

    @Query("""
            select max(d.createdAt) from Digest d
            where d.schedule.originSession.id = :sessionId
            """)
    Instant findLastCreatedAtForSession(@Param("sessionId") Long sessionId);

    @Query(value = """
            SELECT id AS "digestId", user_id AS "userId"
            FROM digests
            WHERE id > :afterId AND id <= :throughId AND indexed_content_hash IS NULL
              AND content !~ '^[[:space:]]*$'
              AND (index_error_code IS NULL OR index_retry_after <= :now)
            ORDER BY id LIMIT :batchSize
            """, nativeQuery = true)
    List<PendingDigest> findPendingIndex(long afterId, long throughId, Instant now, int batchSize);

    interface PendingDigest {
        Long getDigestId();
        Long getUserId();
    }
}
