package com.digest.agent.web.api;

import com.digest.agent.domain.entity.ChatSession;
import com.digest.agent.domain.entity.Digest;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.ChatSessionRepository;
import com.digest.agent.embedding.DigestIndexWorker;
import com.digest.agent.scheduler.ScheduleService;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "console.chat.enabled=false",
        "digest.embedding.poll-delay-ms=3600000",
        "digest.scheduler.poll-delay-ms=3600000",
        "spring.ai.openai.api-key=test-key",
        "digest.embedding.api-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChatHistoryRestartApiTests {

    private static final String SCHEDULE_TITLE = "Утренний дайджест";
    private static final String CONTENT = "## Сводка\nРелиз перенесён на 6 декабря.";

    private static Long sessionId;
    private static Long scheduleId;
    private static Long digestId;

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ChatSessionRepository sessionRepository;
    @Autowired
    private UserService userService;
    @Autowired
    private ScheduleService scheduleService;
    @Autowired
    private DigestService digestService;

    @MockitoBean
    private DigestIndexWorker indexWorker;

    @Test
    @Order(1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void savesScheduleLinkAndDigestBeforeRestart() {
        User user = userService.getDefaultUser();
        ChatSession session = sessionRepository.save(ChatSession.builder()
                .user(user)
                .title("Диалог до перезапуска")
                .build());
        var schedule = scheduleService.createSchedule(user.getId(), SCHEDULE_TITLE,
                "0 0 9 * * *", "Собери сводку", List.of());
        scheduleService.attachOriginSession(user.getId(), schedule.getId(), session.getId());
        Digest digest = digestService.save(user, schedule, SCHEDULE_TITLE, CONTENT);

        sessionId = session.getId();
        scheduleId = schedule.getId();
        digestId = digest.getId();
    }

    @Test
    @Order(2)
    void keepsHistoryAndScheduleLinkAfterRestart() throws Exception {
        mockMvc.perform(get("/api/sessions/" + sessionId + "/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].kind").value("digest"))
                .andExpect(jsonPath("$.items[0].sequence").value("1"))
                .andExpect(jsonPath("$.items[0].content").value(CONTENT))
                .andExpect(jsonPath("$.items[0].digest.id").value(digestId.toString()))
                .andExpect(jsonPath("$.items[0].digest.scheduleId").value(scheduleId.toString()));

        mockMvc.perform(get("/api/schedules/" + scheduleId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.originSessionId").value(sessionId.toString()));

        mockMvc.perform(get("/api/digests/" + digestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(CONTENT))
                .andExpect(jsonPath("$.scheduleId").value(scheduleId.toString()));
    }
}
