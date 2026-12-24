package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.McpServer;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface McpServerRepository extends JpaRepository<McpServer, Long> {

    List<McpServer> findByUserIdOrderByCreatedAtAsc(Long userId);

    List<McpServer> findByUserIdOrderByIdDesc(Long userId, Limit limit);

    List<McpServer> findByUserIdAndIdLessThanOrderByIdDesc(Long userId, Long id,
                                                           Limit limit);

    List<McpServer> findByUserIdAndIdIn(Long userId, Collection<Long> ids);

    Optional<McpServer> findByUserIdAndUrl(Long userId, String url);

    @Modifying
    @Transactional
    @Query(value = """
            insert into mcp_servers (user_id, name, url, api_key, tools_schema)
            values (:userId, :name, :url, :apiKey, cast(:toolsSchema as jsonb))
            on conflict (user_id, url) do nothing
            """, nativeQuery = true)
    void insertIfAbsent(@Param("userId") Long userId, @Param("name") String name,
                        @Param("url") String url, @Param("apiKey") String apiKey,
                        @Param("toolsSchema") String toolsSchema);

    @Modifying
    @Transactional
    @Query(value = """
            update mcp_servers
            set api_key = :apiKey,
                tools_schema = cast(:toolsSchema as jsonb),
                status = cast('ACTIVE' as mcp_status),
                updated_at = now()
            where id = :id and user_id = :userId
            """, nativeQuery = true)
    int updateAuthAndSchema(@Param("id") Long id, @Param("userId") Long userId,
                            @Param("apiKey") String apiKey, @Param("toolsSchema") String toolsSchema);
}
