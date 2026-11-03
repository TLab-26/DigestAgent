package com.digest.agent.repository;

import com.digest.agent.domain.entity.Digest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface DigestRepository extends JpaRepository<Digest, Long> {

}
