package in.opennest.interaction.internal;

import java.net.URI;
import java.net.http.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import in.opennest.OpenNestApplication;
import in.opennest.common.RequestFailure;
import in.opennest.identity.internal.security.SessionPrincipal;
import org.junit.jupiter.api.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.session.data.redis.RedisSessionRepository;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class Phase4IT {
    private final PostgreSQLContainer database = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("opennest_interactions").withUsername("interactions").withPassword("fabricated-interactions-db");
    private final GenericContainer<?> cache = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379).withCommand("redis-server", "--requirepass", "fabricated-interactions-cache");
    private ConfigurableApplicationContext app;
    private final JsonMapper json = new JsonMapper();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeAll void start() {
        database.start();
        cache.start();
        app = new SpringApplication(OpenNestApplication.class, ClockConfiguration.class).run(
                "--server.port=0", "--server.address=127.0.0.1",
                "--OPENNEST_ENVIRONMENT=DEVELOPMENT", "--OPENNEST_TELEGRAM_AUTH_ENABLED=true",
                "--DB_HOST=" + database.getHost(), "--DB_PORT=" + database.getMappedPort(5432),
                "--DB_NAME=" + database.getDatabaseName(), "--DB_USER=" + database.getUsername(), "--DB_PASSWORD=" + database.getPassword(),
                "--REDIS_HOST=" + cache.getHost(), "--REDIS_PORT=" + cache.getMappedPort(6379), "--REDIS_PASSWORD=fabricated-interactions-cache",
                "--TELEGRAM_BOT_USERNAME=OpenNestFixtureBot", "--TELEGRAM_BOT_TOKEN=1234567:AAAAAAAAAAAAAAAAAAAAAAAAAA",
                "--TELEGRAM_OTP_HMAC_KEY=fabricated-phase4-hmac-secret-at-least-32", "--TELEGRAM_WEBHOOK_SECRET=fabricated-phase4-webhook-secret-at-least-32");
    }

    @AfterAll void close() {
        try {
            if (app != null) app.close();
        } finally {
            try { cache.close(); }
            finally { database.close(); }
        }
    }

    /**
     * Proves competing reveals admit exactly ten listings and retries stay free after Redis state is cleared.
     */
    @Test void concurrentDistinctRevealsPermitTenAndRetriesRemainFreeAfterRedisLoss() throws Exception {
        UUID seeker = user(false), owner = user(true);
        var listings = new ArrayList<UUID>();
        for (int i = 0; i < 11; i++) listings.add(property(owner, true));
        var outcomes = race(listings.stream().<Callable<Boolean>>map(id -> () -> {
            try { as(seeker, () -> service().reveal(id, null)); return true; }
            catch (RequestFailure failure) { assertThat(failure.kind()).isEqualTo(RequestFailure.Kind.RATE_LIMITED); return false; }
        }).toList());
        assertThat(outcomes.stream().filter(Boolean::booleanValue).count()).isEqualTo(10);
        UUID repeated = jdbc().queryForObject("select property_id from contact_reveals where tenant_id = ? limit 1", UUID.class, seeker);
        assertThat(race(java.util.stream.IntStream.range(0, 8).<Callable<Boolean>>mapToObj(i -> () -> {
            assertThat(as(seeker, () -> service().reveal(repeated, null))).containsEntry("remainingReveals", 0L); return true;
        }).toList())).containsOnly(true);
        app.getBean(org.springframework.data.redis.core.StringRedisTemplate.class).getConnectionFactory().getConnection().serverCommands().flushDb();
        assertThat(as(seeker, () -> service().reveal(repeated, null))).containsEntry("remainingReveals", 0L);
        assertThat(jdbc().queryForObject("select count(*) from contact_reveals where tenant_id = ?", Long.class, seeker)).isEqualTo(10);
    }

    @Test void contactFailuresDoNotConsumeSlotsOrExposePrivateData() {
        UUID seeker = user(false), unverified = user(false), owner = user(true);
        UUID id = property(owner, true), paused = property(owner, false), missingContact = property(unverified, true);
        failure(RequestFailure.Kind.UNAUTHENTICATED, () -> service().reveal(id, null));
        failure(RequestFailure.Kind.FORBIDDEN, () -> as(owner, () -> service().reveal(id, null)));
        failure(RequestFailure.Kind.NOT_FOUND, () -> as(seeker, () -> service().reveal(paused, null)));
        failure(RequestFailure.Kind.CONTACT_VERIFICATION_REQUIRED, () -> as(seeker, () -> service().reveal(missingContact, null)));
        assertThat(jdbc().queryForObject("select count(*) from contact_reveals where tenant_id = ?", Long.class, seeker)).isZero();
        var disclosed = as(seeker, () -> service().reveal(id, null));
        assertThat(disclosed.get("phoneNumber")).isEqualTo(jdbc().queryForObject("select phone_number from users where id = ?", String.class, owner));
        assertThat(disclosed.get("whatsappUrl")).isEqualTo("https://wa.me/" + disclosed.get("phoneNumber").toString().substring(1));
        assertThat(jdbc().queryForMap("select * from contact_reveals where tenant_id = ?", seeker)).doesNotContainKeys("phone_number", "phoneNumber");
    }

    @Test void quotaClockIsCapturedAfterWaitingAcrossKolkataMidnight() throws Exception {
        UUID seeker = user(false), id = property(user(true), true);
        var clock = app.getBean(ClockJdbc.class);
        Instant before = Instant.parse("2026-11-10T18:29:59Z"), after = before.plusSeconds(2);
        clock.now.set(before);
        try (var connection = database.createConnection(""); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("select id from users where id = ? for update")) {
                statement.setObject(1, seeker); statement.execute();
            }
            var captured = new CountDownLatch(1); clock.captured.set(captured);
            var attempt = executor.submit(() -> as(seeker, () -> service().reveal(id, null)));
            assertThat(captured.await(250, TimeUnit.MILLISECONDS)).isFalse();
            clock.now.set(after); connection.commit();
            assertThat(attempt.get(10, TimeUnit.SECONDS)).containsEntry("revealedDate", LocalDate.of(2026, 11, 11));
            assertThat(jdbc().queryForObject("select created_at from contact_reveals where tenant_id = ?", Timestamp.class, seeker).toInstant()).isEqualTo(after);
            clock.now.set(before);
            assertThat(as(seeker, () -> service().reveal(id, null))).containsEntry("revealedDate", LocalDate.of(2026, 11, 10));
            assertThat(jdbc().queryForObject("select count(*) from contact_reveals where tenant_id = ?", Long.class, seeker)).isEqualTo(2);
        } finally { clock.now.set(null); clock.captured.set(null); }
    }

    @Test void historicalReviewConversionPreservesIdentityTextAndCounts() {
        UUID owner = user(true), seeker = user(false), other = user(false), id = property(owner, true);
        history(seeker, id, owner); history(other, id, owner);
        var review = as(seeker, () -> service().writeReview(id, node("{\"rating\":5,\"issueTag\":\"GENUINE_OWNER\",\"commentText\":\"Original fabricated comment\"}"), false));
        failure(RequestFailure.Kind.CONFLICT, () -> as(seeker, () -> service().writeReview(id, node("{\"rating\":4,\"issueTag\":\"OTHER\"}"), false)));
        var report = as(seeker, () -> service().writeReview(id, null, true));
        assertThat(report).containsEntry("id", review.get("id")).containsEntry("createdAt", review.get("createdAt"))
                .containsEntry("commentText", "Original fabricated comment").containsEntry("isAutoBrokerReport", true).containsEntry("allegationNotice", InteractionStore.ALLEGATION);
        assertThat(as(seeker, () -> service().writeReview(id, null, true))).isEqualTo(report);
        as(other, () -> service().writeReview(id, node("{\"rating\":5,\"issueTag\":\"OTHER\"}"), false));
        assertAggregates(owner, 2, 1);
        assertThat(jdbc().queryForObject("select status from properties where id = ?", String.class, id)).isEqualTo("ACTIVE");
        jdbc().update("update properties set status = 'PAUSED' where id = ?", id);
        assertThat(as(seeker, () -> service().state(id))).containsEntry("hasHistoricalReveal", true);
        failure(RequestFailure.Kind.NOT_FOUND, () -> service().reviews(id, new LinkedMultiValueMap<>()));
    }

    /**
     * Races review creation and repeated reports, then checks one row per pair and exact owner aggregates.
     */
    @Test void concurrentReportsAndReviewsKeepOneRowAndExactOwnerAggregates() throws Exception {
        UUID owner = user(true), id = property(owner, true);
        var seekers = java.util.stream.IntStream.range(0, 10).mapToObj(i -> user(false)).toList();
        seekers.forEach(seeker -> history(seeker, id, owner));
        var operations = new ArrayList<Callable<Boolean>>();
        for (UUID seeker : seekers) {
            operations.add(() -> { as(seeker, () -> service().writeReview(id, null, true)); return true; });
            operations.add(() -> { as(seeker, () -> service().writeReview(id, null, true)); return true; });
            operations.add(() -> {
                try { as(seeker, () -> service().writeReview(id, node("{\"rating\":5,\"issueTag\":\"OTHER\"}"), false)); }
                catch (RequestFailure failure) { assertThat(failure.kind()).isEqualTo(RequestFailure.Kind.CONFLICT); }
                return true;
            });
        }
        assertThat(race(operations)).containsOnly(true);
        assertAggregates(owner, 10, 10);
        assertThat(jdbc().queryForObject("select count(*) from owner_reviews where property_id = ?", Long.class, id)).isEqualTo(10);
    }

    @Test void aggregateFailureRollsBackTheReviewAndUnauthorizedReviewsFailClosed() {
        UUID owner = user(true), seeker = user(false), id = property(owner, true);
        failure(RequestFailure.Kind.FORBIDDEN, () -> as(seeker, () -> service().writeReview(id, null, true)));
        failure(RequestFailure.Kind.FORBIDDEN, () -> as(owner, () -> service().writeReview(id, null, true)));
        history(seeker, id, owner);
        jdbc().execute("alter table users add constraint phase4_rollback_check check (id <> '" + owner + "'::uuid or review_count = 0)");
        try {
            assertThatThrownBy(() -> as(seeker, () -> service().writeReview(id, null, true))).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(jdbc().queryForObject("select count(*) from owner_reviews where property_id = ?", Long.class, id)).isZero();
            assertAggregates(owner, 0, 0);
        } finally { jdbc().execute("alter table users drop constraint phase4_rollback_check"); }
    }

    @Test void reciprocalOwnersCanRevealAndReportWithoutForeignKeyDeadlocks() throws Exception {
        UUID first = user(true), second = user(true), firstListing = property(first, true), secondListing = property(second, true);
        assertThat(race(List.of(
                () -> { as(first, () -> service().reveal(secondListing, null)); return true; },
                () -> { as(second, () -> service().reveal(firstListing, null)); return true; }))).containsOnly(true);
        assertThat(race(List.of(
                () -> { as(first, () -> service().writeReview(secondListing, null, true)); return true; },
                () -> { as(second, () -> service().writeReview(firstListing, null, true)); return true; }))).containsOnly(true);
        assertAggregates(first, 1, 1); assertAggregates(second, 1, 1);
    }

    @Test void publicReviewsPaginateAndCallerStateNeverIncludesContactsOrOtherReviewers() throws Exception {
        UUID owner = user(true), seeker = user(false), stranger = user(false), id = property(owner, true);
        history(seeker, id, owner);
        as(seeker, () -> service().writeReview(id, null, true));
        var page = new LinkedMultiValueMap<String, String>(); page.add("page", "3"); page.add("size", "1");
        assertThat(service().reviews(id, page)).containsEntry("items", List.of()).containsEntry("totalElements", 1L);
        var state = as(stranger, () -> service().state(id));
        assertThat(state).containsEntry("review", null).containsEntry("hasHistoricalReveal", false).doesNotContainKeys("phoneNumber", "reviewerId", "ownerId");
        var publicResult = send("GET", "/api/v1/interactions/listings/" + id + "/reviews", null, null, null);
        assertThat(publicResult.statusCode()).isEqualTo(200);
        assertThat(publicResult.body()).doesNotContain(owner.toString(), seeker.toString(), "phoneNumber", "privateAddress");
        assertThat(publicResult.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(send("GET", "/api/v1/interactions/listings/" + id + "/state", null, null, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/interactions/listings/" + id + "/reviews?sort=rating", null, null, null).statusCode()).isEqualTo(400);
    }

    @Test void authenticatedHttpRequiresCsrfAndStrictBoundedRequests() throws Exception {
        UUID owner = user(true), seeker = user(false), id = property(owner, true);
        String cookie = cookie(seeker);
        String path = "/api/v1/interactions/listings/" + id;
        assertThat(send("POST", path + "/reveal-phone", "{}", cookie, null).statusCode()).isEqualTo(403);
        String csrf = node(send("GET", "/api/v1/auth/csrf", null, cookie, null).body()).get("token").stringValue();
        assertThat(send("POST", path + "/reveal-phone", "{}", cookie, csrf).statusCode()).isEqualTo(200);
        assertThat(send("POST", path + "/reviews", "{\"rating\":5,\"rating\":1,\"issueTag\":\"OTHER\"}", cookie, csrf).statusCode()).isEqualTo(400);
        assertThat(send("POST", path + "/reviews", "{\"rating\":5,\"issueTag\":\"ASKED_BROKERAGE\"}", cookie, csrf).statusCode()).isEqualTo(400);
        assertThat(send("POST", path + "/reviews", "{\"rating\":5,\"issueTag\":\"OTHER\",\"commentText\":\"" + "x".repeat(9000) + "\"}", cookie, csrf).statusCode()).isEqualTo(413);
        assertThat(send("POST", path + "/reviews", "{\"rating\":5,\"issueTag\":\"OTHER\"}", cookie, csrf).statusCode()).isEqualTo(200);
        assertThat(send("POST", path + "/report-brokerage", "{}", cookie, csrf).statusCode()).isEqualTo(200);
    }

    private JdbcTemplate jdbc() { return app.getBean(JdbcTemplate.class); }
    private InteractionService service() { return app.getBean(InteractionService.class); }
    private JsonNode node(String body) { return json.readTree(body); }
    /**
     * Creates a fabricated account and optionally assigns a synthetic non-callable contact for reveal tests.
     */
    private UUID user(boolean verified) {
        UUID id = UUID.randomUUID();
        jdbc().update("insert into users (id, full_name) values (?, 'Fabricated Phase 4 account')", id);
        if (verified) jdbc().update("update users set phone_number = ?, phone_verified_at = current_timestamp where id = ?",
                "+910" + String.format("%09d", jdbc().queryForObject("select count(*) from users", Long.class)), id);
        return id;
    }
    /**
     * Creates a fabricated entire-flat listing with the requested publication visibility for interaction tests.
     */
    private UUID property(UUID owner, boolean published) {
        UUID id = UUID.randomUUID();
        jdbc().update("insert into properties (id, owner_id, title, description, category, flat_rental_mode, status, city, locality, private_address, latitude, longitude, monthly_rent, security_deposit, bedrooms, whole_flat_available, max_occupants) values (?,?,'Fabricated Phase 4 listing','Fabricated test listing','FLAT','ENTIRE_FLAT',?,'pune','test locality','Private fabricated address',18.52,73.86,25000,50000,2,true,4)", id, owner, published ? "ACTIVE" : "PAUSED");
        return id;
    }
    private void history(UUID seeker, UUID listing, UUID owner) {
        jdbc().update("insert into contact_reveals (id, tenant_id, property_id, owner_id, created_at) values (?,?,?,?,current_timestamp - interval '3 days')", UUID.randomUUID(), seeker, listing, owner);
    }
    private void assertAggregates(UUID owner, long reviews, long reports) {
        var result = jdbc().queryForMap("select review_count, broker_report_count, average_rating from users where id = ?", owner);
        assertThat(result).containsEntry("review_count", reviews).containsEntry("broker_report_count", reports);
        assertThat(result.get("average_rating")).isEqualTo(jdbc().queryForObject("select avg(rating) from owner_reviews where owner_id = ?", java.math.BigDecimal.class, owner));
    }
    private <T> T as(UUID id, Supplier<T> work) {
        var previous = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                new SessionPrincipal(id, "development:primary", Instant.now()), null, List.of())));
        try { return work.get(); } finally { SecurityContextHolder.setContext(previous); }
    }
    private void failure(RequestFailure.Kind kind, Supplier<?> work) {
        assertThatThrownBy(work::get).isInstanceOfSatisfying(RequestFailure.class, failure -> assertThat(failure.kind()).isEqualTo(kind));
    }
    /**
     * Releases coordinated virtual-thread tasks together and returns their results within bounded deadlines.
     */
    private List<Boolean> race(List<Callable<Boolean>> work) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var start = new CountDownLatch(1); var futures = new ArrayList<Future<Boolean>>();
            for (var task : work) futures.add(executor.submit(() -> { start.await(); return task.call(); }));
            start.countDown(); var results = new ArrayList<Boolean>();
            for (var task : futures) results.add(task.get(60, TimeUnit.SECONDS));
            return results;
        }
    }
    private String cookie(UUID id) {
        return cookie(app.getBean(RedisSessionRepository.class), id);
    }
    private <S extends org.springframework.session.Session> String cookie(org.springframework.session.SessionRepository<S> repository, UUID id) {
        S session = repository.createSession();
        session.setAttribute("SPRING_SECURITY_CONTEXT", new SecurityContextImpl(UsernamePasswordAuthenticationToken.authenticated(
                new SessionPrincipal(id, "development:primary", Instant.now()), null, List.of())));
        repository.save(session);
        return "OPENNEST_SESSION=" + Base64.getEncoder().encodeToString(session.getId().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    /**
     * Sends a bounded test HTTP request with optional body, session cookie and CSRF token.
     */
    private HttpResponse<String> send(String method, String path, String body, String cookie, String csrf) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.getEnvironment().getProperty("local.server.port") + path)).timeout(Duration.ofSeconds(20));
        if (cookie != null) request.header("Cookie", cookie);
        if (csrf != null) request.header("X-CSRF-TOKEN", csrf);
        if (body != null) request.header("Content-Type", "application/json");
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {
        @Bean @Primary ClockJdbc clockJdbc(javax.sql.DataSource dataSource) { return new ClockJdbc(dataSource); }
    }
    static class ClockJdbc extends JdbcTemplate {
        final AtomicReference<Instant> now = new AtomicReference<>();
        final AtomicReference<CountDownLatch> captured = new AtomicReference<>();
        ClockJdbc(javax.sql.DataSource dataSource) { super(dataSource); }
        /**
         * Substitutes only the controlled quota-clock query and delegates every other query to the real database.
         */
        @Override public <T> T queryForObject(String sql, RowMapper<T> mapper) {
            if (sql.equals("select clock_timestamp()") && now.get() != null) {
                Instant instant = now.get();
                if (captured.get() != null) captured.get().countDown();
                return (T) instant;
            }
            return super.queryForObject(sql, mapper);
        }
    }
}
