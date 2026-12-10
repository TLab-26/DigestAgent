package com.digest.agent.web.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ReadApiController {

    private final DigestApiService digestApiService;
    private final ScheduleApiService scheduleApiService;
    private final SourceApiService sourceApiService;

    public ReadApiController(DigestApiService digestApiService,
                             ScheduleApiService scheduleApiService,
                             SourceApiService sourceApiService) {
        this.digestApiService = digestApiService;
        this.scheduleApiService = scheduleApiService;
        this.sourceApiService = sourceApiService;
    }

    @GetMapping("/digests")
    public ApiDtos.PageDto<ApiDtos.DigestSummaryDto> digests(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return digestApiService.list(limit, cursor);
    }

    @GetMapping("/digests/{digestId}")
    public ApiDtos.DigestDetailDto digest(@PathVariable Long digestId) {
        return digestApiService.get(digestId);
    }

    @GetMapping("/schedules")
    public ApiDtos.PageDto<ApiDtos.ScheduleDto> schedules(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return scheduleApiService.list(limit, cursor);
    }

    @GetMapping("/schedules/{scheduleId}")
    public ApiDtos.ScheduleDto schedule(@PathVariable Long scheduleId) {
        return scheduleApiService.get(scheduleId);
    }

    @GetMapping("/sources")
    public ApiDtos.PageDto<ApiDtos.SourceDto> sources(
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return sourceApiService.list(limit, cursor);
    }
}
