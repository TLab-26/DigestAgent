package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.McpServer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface McpServerRepository extends JpaRepository<McpServer, Long> {

    List<McpServer> findByUserIdOrderByCreatedAtAsc(Long userId);

    List<McpServer> findByUserIdAndIdIn(Long userId, Collection<Long> ids);
}
