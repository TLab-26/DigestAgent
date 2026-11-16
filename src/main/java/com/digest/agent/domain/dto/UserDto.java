package com.digest.agent.domain.dto;

import java.time.LocalTime;

public record UserDto(Long id,
                      String username,
                      String timezone,
                      LocalTime digestTime){}