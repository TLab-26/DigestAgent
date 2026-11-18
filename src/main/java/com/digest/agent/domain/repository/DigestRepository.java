package com.digest.agent.domain.repository;

import com.digest.agent.domain.entity.Digest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface DigestRepository extends JpaRepository<Digest, Long> {

}
