package com.digest.agent.repository;

import com.digest.agent.domain.entity.DigestChunk;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DigestChunkRepository extends JpaRepository<DigestChunk, Long> {


}
