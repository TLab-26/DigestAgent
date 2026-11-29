package com.digest.agent.service;

import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public Optional<User> findDefaultUser() {
        return userRepository.findByUsername("default");
    }

    @Transactional
    public User getDefaultUser() {
        return findDefaultUser()
                .orElseGet(() -> userRepository.save(
                        User.builder()
                                .username("default")
                                .timezone("Europe/Moscow")
                                .build()
                ));
    }
}