package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.ChatSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface ChatSessionRepository extends JpaRepository<ChatSession, Long> {
    List<ChatSession> findByUserIdOrderByUpdatedAtDesc(Long userId);

    @Modifying
    @Transactional
    @Query("""
        update ChatSession s
           set s.summary = :summary,
               s.summaryUntilMessageId = :newCheckpointId
         where s.id = :id
           and (s.summaryUntilMessageId is null or s.summaryUntilMessageId < :newCheckpointId)
        """)
    int updateSummaryIfNewer(@Param("id") Long id,
                             @Param("newCheckpointId") Long newCheckpointId,
                             @Param("summary") String summary);

    @Modifying
    @Transactional
    @Query("update ChatSession s set s.summaryUntilMessageId = :newCheckpointId where s.id = :id")
    void updateSummaryUntilMessageId(@Param("id") Long id,
                                    @Param("newCheckpointId") Long newCheckpointId);
}
