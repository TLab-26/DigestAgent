package com.digest.agent.web;

import com.digest.agent.domain.entity.Digest;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;

@RestController
@RequiredArgsConstructor
public class DigestController {

    private static final MediaType HTML_UTF8 = new MediaType("text", "html", StandardCharsets.UTF_8);

    private final DigestService digestService;
    private final UserService userService;

    @GetMapping(value = DigestRoutes.ROOT + "/{digestId}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> getDigest(@PathVariable("digestId") Long digestId) {
        return userService.findDefaultUser()
                .flatMap(user -> digestService.find(digestId, user.getId()))
                .map(digest -> ResponseEntity.ok().contentType(HTML_UTF8).body(page(digest)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private String page(Digest digest) {
        return """
                <!doctype html>
                <html lang="ru">
                <meta charset="utf-8">
                <title>%s</title>
                <h1>%s</h1>
                <pre style="white-space: pre-wrap">%s</pre>
                </html>
                """.formatted(HtmlUtils.htmlEscape(digest.getTitle()), HtmlUtils.htmlEscape(digest.getTitle()),
                HtmlUtils.htmlEscape(digest.getContent()));
    }
}
