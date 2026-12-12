package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.ChatMessage;
import com.digest.agent.domain.enums.MessageRole;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findTop20BySessionIdOrderByCreatedAtDesc(Long sessionId);

    List<ChatMessage> findBySessionIdOrderByCreatedAtAsc(Long sessionId);

    Optional<ChatMessage> findByIdAndSessionId(Long id, Long sessionId);

    Optional<ChatMessage> findFirstBySessionIdAndRoleOrderByCreatedAtDescIdDesc(Long sessionId, MessageRole role);

    Optional<ChatMessage> findFirstBySessionIdAndRequestIdAndRoleOrderByCreatedAtDescIdDesc(
            Long sessionId, UUID requestId, MessageRole role);

    Optional<ChatMessage> findFirstBySessionIdAndRequestIdAndRoleOrderByCreatedAtAscIdAsc(
            Long sessionId, UUID requestId, MessageRole role);

    boolean existsBySessionIdAndRoleAndDoneFalse(Long sessionId, MessageRole role);

    List<ChatMessage> findBySessionIdAndRequestIdOrderByCreatedAtAscIdAsc(Long sessionId, UUID requestId);

    @Modifying
    @Transactional
    @Query("""
            update ChatMessage m
               set m.requestId = :requestId
             where m.session.id = :sessionId
               and m.id > :afterId
               and m.requestId is null
            """)
    int attachRequestId(@Param("sessionId") Long sessionId,
                        @Param("requestId") UUID requestId,
                        @Param("afterId") Long afterId);

    @Modifying
    @Transactional
    @Query(value = """
            update chat_messages
               set request_status = :status,
                   updated_at = now()
             where session_id = :sessionId
               and request_id = :requestId
               and role = 'user'
            """, nativeQuery = true)
    void updateRequestStatus(@Param("sessionId") Long sessionId,
                             @Param("requestId") UUID requestId,
                             @Param("status") String status);

    @Modifying
    @Transactional
    @Query(value = """
            update chat_messages
               set done = :done,
                   request_status = :status,
                   error_code = :errorCode,
                   error_message = :errorMessage,
                   updated_at = now()
             where session_id = :sessionId
               and request_id = :requestId
               and role = 'user'
            """, nativeQuery = true)
    void finishRequest(@Param("sessionId") Long sessionId,
                       @Param("requestId") UUID requestId,
                       @Param("done") boolean done,
                       @Param("status") String status,
                       @Param("errorCode") String errorCode,
                       @Param("errorMessage") String errorMessage);

    @Modifying
    @Transactional
    @Query(value = """
            update chat_messages
               set done = true,
                   request_status = 'failed',
                   error_code = 'REQUEST_INTERRUPTED',
                   error_message = :message,
                   updated_at = now()
             where request_id is not null
               and role = 'user'
               and done = false
            """, nativeQuery = true)
    int failInterrupted(@Param("message") String message);

    @Query("""
            select max(m.createdAt) from ChatMessage m
            where m.session.id = :sessionId
            """)
    Instant findLastCreatedAt(@Param("sessionId") Long sessionId);

    @Query("""
            select count(m) from ChatMessage m
            where m.session.id = :sessionId
              and m.id > coalesce(
                  (select s.summaryUntilMessageId from ChatSession s where s.id = :sessionId),
                  0)
            """)
    long countUnsummarized(@Param("sessionId") Long sessionId);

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
