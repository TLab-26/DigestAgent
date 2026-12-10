package com.digest.agent.web.api;

import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.DigestRepository;
import com.digest.agent.service.UserService;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
public class DigestApiService {

    private final DigestRepository digestRepository;
    private final UserService userService;

    public DigestApiService(DigestRepository digestRepository, UserService userService) {
        this.digestRepository = digestRepository;
        this.userService = userService;
    }

    @Transactional(readOnly = true)
    public ApiDtos.PageDto<ApiDtos.DigestSummaryDto> list(Integer limit, String cursor) {
        int size = ChatApiService.limit(limit);
        Long cursorId = ChatApiService.cursor(cursor);
        User user = userService.getDefaultUser();
        var pageLimit = Limit.of(size + 1);
        List<Digest> found = cursorId == null
                ? digestRepository.findByUserIdOrderByIdDesc(user.getId(), pageLimit)
                : digestRepository.findByUserIdAndIdLessThanOrderByIdDesc(user.getId(), cursorId, pageLimit);
        boolean hasNext = found.size() > size;
        List<Digest> page = hasNext ? found.subList(0, size) : found;
        List<ApiDtos.DigestSummaryDto> items = new ArrayList<>(page.size());
        for (Digest digest : page) {
            items.add(summary(digest, user));
        }
        String next = hasNext && !page.isEmpty() ? page.get(page.size() - 1).getId().toString() : null;
        return new ApiDtos.PageDto<>(items, next);
    }

    @Transactional(readOnly = true)
    public ApiDtos.DigestDetailDto get(Long digestId) {
        User user = userService.getDefaultUser();
        Digest digest = digestRepository.findByIdAndUserId(digestId, user.getId())
                .orElseThrow(() -> ApiException.notFound("DIGEST_NOT_FOUND", "Сводка не найдена."));
        return new ApiDtos.DigestDetailDto(digest.getId().toString(), digest.getTitle(),
                digest.getCreatedAt(), user.getTimezone(),
                digest.getSchedule() == null ? null : digest.getSchedule().getId().toString(),
                digest.getSchedule() == null ? null : digest.getSchedule().getTitle(),
                digest.getContent() == null ? "" : digest.getContent());
    }

    private ApiDtos.DigestSummaryDto summary(Digest digest, User user) {
        return new ApiDtos.DigestSummaryDto(digest.getId().toString(), digest.getTitle(),
                digest.getCreatedAt(), user.getTimezone(),
                digest.getSchedule() == null ? null : digest.getSchedule().getId().toString(),
                digest.getSchedule() == null ? null : digest.getSchedule().getTitle());
    }
}
