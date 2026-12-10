package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.Schedule;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface ScheduleRepository extends JpaRepository<Schedule, Long> {
    @Query("""
            select s.id from Schedule s
            where s.isActive = true
              and s.deletedAt is null
              and s.id > :afterId
              and (s.nextRunAt is null or s.nextRunAt <= :now)
              and (s.lockedUntil is null or s.lockedUntil <= :now)
            order by s.id
            """)
    List<Long> findDueIds(@Param("now") Instant now, @Param("afterId") long afterId, Limit limit);

    @Query(value = "select * from schedules where id = :id for update skip locked", nativeQuery = true)
    Optional<Schedule> findForExecution(@Param("id") Long id);

    @Transactional
    @Modifying
    @Query(value = """
            update schedules set locked_until = :retryAt
            where id = :id and is_active and deleted_at is null
              and next_run_at is not distinct from :storedNextRunAt
              and (locked_until is null or locked_until <= :now)
            """, nativeQuery = true)
    void deferFailedRun(@Param("id") Long id, @Param("storedNextRunAt") Instant storedNextRunAt,
                        @Param("now") Instant now, @Param("retryAt") Instant retryAt);

    @EntityGraph(attributePaths = "mcpServers")
    List<Schedule> findByUserIdAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(Long userId);

    @EntityGraph(attributePaths = "mcpServers")
    List<Schedule> findByUserIdAndActiveTrueAndDeletedAtIsNullOrderByNextRunAtAscIdAsc(Long userId);

    @EntityGraph(attributePaths = "mcpServers")
    Optional<Schedule> findByIdAndUserId(Long id, Long userId);

    @Modifying
    @Transactional
    @Query(value = """
            update schedules
               set last_error_code = :code,
                   last_error_message = :message,
                   last_error_at = :at
             where id = :id
            """, nativeQuery = true)
    void recordFailure(@Param("id") Long id, @Param("code") String code,
                       @Param("message") String message, @Param("at") Instant at);

    @Modifying
    @Transactional
    @Query("""
            update Schedule s
               set s.lastErrorCode = null,
                   s.lastErrorMessage = null,
                   s.lastErrorAt = null
             where s.id = :id
            """)
    void clearFailure(@Param("id") Long id);

    @EntityGraph(attributePaths = "mcpServers")
    List<Schedule> findByUserIdAndDeletedAtIsNullOrderByIdDesc(Long userId, Limit limit);

    @EntityGraph(attributePaths = "mcpServers")
    List<Schedule> findByUserIdAndDeletedAtIsNullAndIdLessThanOrderByIdDesc(Long userId, Long id, Limit limit);
}