package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.ChatMessage;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findTop20BySessionIdOrderByCreatedAtDesc(Long sessionId);

    List<ChatMessage> findBySessionIdOrderByCreatedAtAsc(Long sessionId);

    long countBySessionId(Long sessionId);

    @Query("""
            select m from ChatMessage m
            where m.session.id = :sessionId
              and (:afterId is null or m.id > :afterId)
            order by m.id asc
            """)
    List<ChatMessage> findMessagesAfterId(@Param("sessionId") Long sessionId,
                                          @Param("afterId") Long afterId,
                                          Pageable pageable);
}
