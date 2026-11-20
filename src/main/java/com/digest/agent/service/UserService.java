package com.digest.agent.service;

import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    @Transactional
    public User getDefaultUser() {
        return userRepository.findByUsername("default")
                .orElseGet(() -> userRepository.save(
                        User.builder()
                                .username("default")
                                .timezone("Europe/Moscow")
                                .build()
                ));
    }
}