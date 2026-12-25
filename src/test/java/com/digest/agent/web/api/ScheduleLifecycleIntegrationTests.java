package com.digest.agent.web.api;

import com.digest.agent.domain.entity.Schedule;
import com.digest.agent.domain.entity.User;
import com.digest.agent.domain.repository.ScheduleRepository;
import com.digest.agent.embedding.DigestIndexWorker;
import com.digest.agent.harness.tools.DigestAgentTools;
import com.digest.agent.harness.tools.SchedulerTools;
import com.digest.agent.scheduler.DigestScheduleTask;
import com.digest.agent.scheduler.ScheduleService;
import com.digest.agent.scheduler.SchedulerRunner;
import com.digest.agent.scheduler.SchedulerWorker;
import com.digest.agent.service.DigestService;
import com.digest.agent.service.UserService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "console.chat.enabled=false",
        "spring.ai.openai.api-key=test-key"
})
@AutoConfigureMockMvc
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScheduleLifecycleIntegrationTests {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    private static Long legacyId;
    private static Long pausedId;
    private static Long deletedActiveId;
    private static Long deletedPausedId;
    private static Long digestId;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) throws SQLException {
        // После закрытия первого контекста оставляем ту же БД уже с применёнными миграциями.
        if (legacyId == null) {
            Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                    .locations("classpath:db/migration").target("6").load().migrate();
            try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO users (username) VALUES ('default')");
                try (var result = statement.executeQuery("""
                        INSERT INTO schedules (user_id, title, cron_expression, prompt_template, is_active,
                                               next_run_at, locked_until)
                        SELECT id, 'До V7', '0 0 9 * * *', 'Промпт', false,
                               now() - interval '1 day', now() + interval '5 minutes'
                        FROM users WHERE username = 'default' RETURNING id
                        """)) {
                    result.next();
                    legacyId = result.getLong(1);
                }
            }
        }
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private SchedulerTools tools;
    @Autowired private ScheduleService service;
    @Autowired private ScheduleRepository schedules;
    @Autowired private UserService users;
    @Autowired private DigestService digests;
    @Autowired private SchedulerRunner runner;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mockMvc;
    @MockitoBean private DigestScheduleTask task;
    @MockitoBean private SchedulerWorker schedulerWorker;
    @MockitoBean private DigestIndexWorker indexWorker;

    @Test
    @Order(1)
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
    void migratesResumesPausesAndDeletesWithoutLaunchingOrLosingDigests() throws Exception {
        User user = users.getDefaultUser();
        ToolContext context = new ToolContext(Map.of(DigestAgentTools.CTX_USER_ID, user.getId(),
                DigestAgentTools.CTX_TIMEZONE, user.getTimezone()));
        // Flyway при запуске приложения применяет V7 и последующие миграции.
        assertThat(jdbc.queryForObject("SELECT success FROM flyway_schema_history WHERE version = '7'", Boolean.class)).isTrue();
        assertState(legacyId, "paused");
        Schedule legacy = schedules.findById(legacyId).orElseThrow();
        assertThat(legacy.getDeletedAt()).isNull();
        assertThat(legacy.getLockedUntil()).isNotNull();
        Instant beforeLegacyResume = Instant.now();
        assertThat(tools.updateSchedule(legacyId, null, null, null, true, null, null, context)).contains("активно");
        Schedule resumed = schedules.findById(legacyId).orElseThrow();
        assertThat(resumed.getLockedUntil()).isNull();
        assertThat(resumed.getNextRunAt()).isAfter(beforeLegacyResume);

        Schedule paused = create(user, "Приостановленное");
        pausedId = paused.getId();
        jdbc.update("UPDATE schedules SET next_run_at = now() - interval '1 day', locked_until = now() + interval '5 minutes' WHERE id = ?", pausedId);
        assertThat(tools.updateSchedule(pausedId, null, null, null, false, null, null, context))
                .contains("на паузе", "следующий запуск: не запланирован");
        assertState(pausedId, "paused");
        assertThat(schedules.findById(pausedId).orElseThrow().getLockedUntil()).isNull();
        Instant beforeResume = Instant.now();
        assertThat(tools.updateSchedule(pausedId, null, null, null, true, null, null, context)).contains("активно");
        assertState(pausedId, "active");
        assertThat(schedules.findById(pausedId).orElseThrow().getNextRunAt()).isAfter(beforeResume);
        tools.updateSchedule(pausedId, null, null, null, false, null, null, context);

        Schedule active = create(user, "Удалённое активное");
        deletedActiveId = active.getId();
        digestId = digests.save(user, active, "Сводка", "Сохранённая история").getId();
        assertThat(tools.deleteSchedule(deletedActiveId, context)).contains("Расписание удалено");
        Schedule toDelete = create(user, "Удалённое приостановленное");
        deletedPausedId = toDelete.getId();
        tools.updateSchedule(deletedPausedId, null, null, null, false, null, null, context);
        assertThat(tools.deleteSchedule(deletedPausedId, context)).contains("Расписание удалено");
        assertThat(tools.updateSchedule(deletedActiveId, null, null, null, true, null, null, context)).contains("Не удалось обновить");
        assertThat(tools.updateSchedule(deletedPausedId, null, null, null, true, null, null, context)).contains("Не удалось обновить");
        assertStoredStates();
        assertNoRuns();
        assertDigest();

        // После возобновления реально наступивший плановый запуск снова исполняется.
        jdbc.update("UPDATE schedules SET next_run_at = now() - interval '1 minute' WHERE id = ?", legacyId);
        Instant beforeRun = Instant.now();
        runner.run(legacyId);
        verify(task).execute(argThat(schedule -> schedule.getId().equals(legacyId)));
        Schedule completed = schedules.findById(legacyId).orElseThrow();
        assertThat(completed.getLastRunAt()).isNotNull();
        assertThat(completed.getNextRunAt()).isAfter(beforeRun);
    }

    @Test
    @Order(2)
    void preservesStatesAndHistoryOnRestart() throws Exception {
        assertStoredStates();
        assertNoRuns();
        assertDigest();
    }

    private Schedule create(User user, String title) {
        return service.createSchedule(user.getId(), title, "0 0 9 * * *", "Собери сводку", List.of());
    }

    private void assertState(Long id, String state) throws Exception {
        var result = mockMvc.perform(get("/api/schedules/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value(state));
        if (!"active".equals(state)) {
            result.andExpect(jsonPath("$.nextRunAt").value(nullValue()));
        }
    }

    private void assertStoredStates() throws Exception {
        assertState(legacyId, "active");
        assertState(pausedId, "paused");
        assertState(deletedActiveId, "deleted");
        assertState(deletedPausedId, "deleted");
        mockMvc.perform(get("/api/schedules"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value(pausedId.toString()))
                .andExpect(jsonPath("$.items[1].id").value(legacyId.toString()));
    }

    private void assertNoRuns() {
        // Даже если расписание было выбрано до смены состояния, исполнитель проверяет его повторно.
        assertThat(schedules.findDueIds(Instant.now().plusSeconds(172800), 0, Limit.of(100)))
                .contains(legacyId).doesNotContain(pausedId, deletedActiveId, deletedPausedId);
        runner.run(pausedId);
        runner.run(deletedActiveId);
        runner.run(deletedPausedId);
        verify(task, never()).execute(any());
    }

    private void assertDigest() throws Exception {
        mockMvc.perform(get("/api/digests/" + digestId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduleId").value(deletedActiveId.toString()))
                .andExpect(jsonPath("$.content").value("Сохранённая история"));
    }
}
