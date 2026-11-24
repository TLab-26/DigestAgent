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
    @Query("delete from DigestChunk c where c.digest.id = :digestId")
    void deleteByDigestId(Long digestId);
}
