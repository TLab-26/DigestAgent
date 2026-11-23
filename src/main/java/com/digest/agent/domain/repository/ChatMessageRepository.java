package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.ChatMessage;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findTop20BySessionIdOrderByCreatedAtDesc(Long sessionId);

    List<ChatMessage> findBySessionIdOrderByCreatedAtAsc(Long sessionId);

    /**
     * Сколько сообщений ещё не покрыто сжатием.
     * coalesce(..., 0): у новой сессии summaryUntilMessageId = null → считаем все.
     */
    @Query("""
            select count(m) from ChatMessage m
            where m.session.id = :sessionId
              and m.id > coalesce(
                  (select s.summaryUntilMessageId from ChatSession s where s.id = :sessionId),
                  0)
            """)
    long countUnsummarized(@Param("sessionId") Long sessionId);

    /**
     * Сообщения после чекпоинта, ограниченные batch-размером.
     */
    @Query("""
        select m from ChatMessage m
        where m.session.id = :sessionId
          and m.id > coalesce(:afterId, 0)
        order by m.id asc
        """)
    List<ChatMessage> findMessagesAfterId(@Param("sessionId") Long sessionId,
                                          @Param("afterId") Long afterId,
                                          Limit limit);
}
