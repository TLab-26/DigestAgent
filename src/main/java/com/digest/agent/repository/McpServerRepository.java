package com.digest.agent.repository;

import com.digest.agent.domain.entity.McpServer;
import com.digest.agent.domain.enums.McpStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface McpServerRepository extends JpaRepository<McpServer, Long> {

    List<McpServer> findAllByUserId(Long userId);

    List<McpServer> findAllByUserIdAndStatus(Long userId, McpStatus status);

    Optional<McpServer> findByUserIdAndUrl(Long userId, String url);

    Optional<McpServer> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndUrl(Long userId, String url);

    void deleteByIdAndUserId(Long id, Long userId);

    @Modifying
    @Query("UPDATE McpServer m SET m.status = :status, m.updatedAt = :now WHERE m.id = :id")
    int updateStatus(Long id, McpStatus status, Instant now);

    @Modifying
    @Query("UPDATE McpServer m SET m.toolsSchema = :toolsSchema, m.status = :status, m.updatedAt = :now WHERE m.id = :id")
    int updateToolsSchemaAndStatus(Long id, String toolsSchema, McpStatus status, Instant now);
}
