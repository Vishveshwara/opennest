package in.opennest.identity.internal.telegram;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import com.sun.net.httpserver.HttpExchange;
import in.opennest.OpenNestApplication;
import in.opennest.identity.internal.google.ControlledGoogle;
import in.opennest.listing.internal.FrontendStorageFixture;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class FrontendBrowserHarness {
    private static final UUID ADMIN_ACCOUNT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private final String primaryUi = "http://localhost:" + Integer.getInteger("opennest.frontend.primary-port", 3000);
    private final PostgreSQLContainer database = new PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("opennest_frontend").withUsername("frontend").withPassword("fabricated-browser-db");
    private final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379).withCommand("redis-server", "--requirepass", "fabricated-browser-cache");
    private ConfigurableApplicationContext app;
    private String apiOrigin;
    private final Map<String, Long> senders = new ConcurrentHashMap<>();
    private final AtomicLong updates = new AtomicLong(100);
    private final AtomicLong chats = new AtomicLong(6_000_000_000L);
    private final JsonMapper json = new JsonMapper();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String controlSecret = UUID.randomUUID().toString();

    @BeforeAll void start() throws Exception {
        database.start();
        redis.start();
        try (var socket = new ServerSocket(0)) {
            apiOrigin = "http://localhost:" + socket.getLocalPort();
        }
        app = new SpringApplication(OpenNestApplication.class, BotConfiguration.class, FrontendStorageFixture.class)
                .run(settings().entrySet().stream().map(entry -> "--" + entry.getKey() + "=" + entry.getValue()).toArray(String[]::new));
        seedPublicSearch();
        seedAdmin();
        app.getBean(FrontendStorageFixture.BrowserStorage.class).server().createContext("/telegram", this::provider);
        app.getBean(FrontendStorageFixture.BrowserStorage.class).server().createContext("/google", this::provider);
    }

    @AfterAll void close() {
        try {
            if (app != null) app.close();
        } finally {
            try { redis.close(); }
            finally { database.close(); }
        }
    }

    @Test void runBrowserAcceptanceAgainstRealIsolatedStores() throws Exception {
        Path frontend = Path.of(System.getProperty("user.dir")).resolveSibling("frontend");
        if (!java.nio.file.Files.exists(frontend.resolve("package.json"))) frontend = Path.of(System.getProperty("user.dir"), "frontend");
        boolean windows = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");
        var command = windows ? List.of("cmd.exe", "/d", "/c", "npm", "run", "test:e2e", "--", "--project=chromium")
                : List.of("npm", "run", "test:e2e", "--", "--project=chromium");
        var builder = new ProcessBuilder(command).directory(frontend.toFile()).redirectErrorStream(true);
        builder.environment().putAll(Map.of("OPENNEST_E2E_REAL", "1", "E2E_PRIMARY_API", apiOrigin,
                "E2E_CONTROL_ORIGIN", app.getBean(FrontendStorageFixture.BrowserStorage.class).origin(),
                "E2E_CONTROL_SECRET", controlSecret, "E2E_PRIMARY_UI", primaryUi));
        Process process = builder.start();
        var output = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        try {
            var pump = output.submit(() -> process.inputReader().lines().forEach(System.out::println));
            assertThat(process.waitFor(8, TimeUnit.MINUTES)).as("Browser acceptance finishes within eight minutes").isTrue();
            pump.get(10, TimeUnit.SECONDS);
            assertThat(process.exitValue()).as("Real-store browser acceptance exit status").isZero();
        } finally { if (process.isAlive()) process.descendants().forEach(ProcessHandle::destroyForcibly); process.destroyForcibly(); output.shutdownNow(); }
    }

    private void provider(HttpExchange exchange) throws IOException {
        try (exchange) {
            String supplied = exchange.getRequestHeaders().getFirst("X-Control-Secret");
            if (!exchange.getRequestMethod().equals("POST") || supplied == null
                    || !MessageDigest.isEqual(controlSecret.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
                reply(exchange, 403, Map.of("status", "DENIED")); return;
            }
            try {
                byte[] bytes = exchange.getRequestBody().readNBytes(8193);
                if (bytes.length > 8192) { reply(exchange, 413, Map.of("status", "REJECTED")); return; }
                var body = json.readTree(bytes);
                if (body.has("googleUrl")) {
                    String path = app.getBean(ControlledGoogle.class).callback(body.get("googleUrl").asString(), "browser-member", "");
                    reply(exchange, 200, Map.of("location", apiOrigin + path));
                    return;
                }
                String number = body.path("phoneNumber").asString("");
                var link = URI.create(body.path("botUrl").asString(""));
                String query = link.getRawQuery();
                if (!number.matches("\\+910[0-9]{9}") || !"t.me".equals(link.getHost()) || query == null || !query.startsWith("start=")) {
                    reply(exchange, 400, Map.of("status", "REJECTED")); return;
                }
                String token = URLDecoder.decode(query.substring("start=".length()), StandardCharsets.UTF_8);
                long chat = senders.computeIfAbsent(number, ignored -> chats.incrementAndGet());
                webhook(event(chat, Map.of("text", "/start " + token)));
                Thread.sleep(1050);
                webhook(event(chat, Map.of("contact", Map.of("user_id", chat, "phone_number", number, "first_name", "Fabricated"))));
                String code = app.getBean(ControlledTelegram.class).codes.remove(chat);
                if (code == null) { reply(exchange, 409, Map.of("status", "NOT_READY")); return; }
                reply(exchange, 200, Map.of("code", code));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); reply(exchange, 503, Map.of("status", "UNAVAILABLE"));
            } catch (Exception failure) { reply(exchange, 500, Map.of("status", "FAILED")); }
        }
    }

    private void webhook(JsonNode update) throws Exception {
        var response = http.send(HttpRequest.newBuilder(URI.create(apiOrigin + "/api/v1/webhooks/telegram"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .header("X-Telegram-Bot-Api-Secret-Token", app.getBean(TelegramSettings.class).webhookSecret())
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(update))).build(), HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() != 204) throw new IllegalStateException("Controlled browser webhook failed");
    }

    private JsonNode event(long chat, Map<String, Object> content) {
        var message = new LinkedHashMap<>(content);
        message.putAll(Map.of("date", Instant.now().getEpochSecond(), "chat", Map.of("id", chat, "type", "private"),
                "from", Map.of("id", chat, "is_bot", false)));
        return json.readTree(json.writeValueAsString(Map.of("update_id", updates.incrementAndGet(), "message", message)));
    }

    private void reply(HttpExchange exchange, int status, Map<String, String> body) throws IOException {
        byte[] bytes = json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void seedPublicSearch() {
        var jdbc = app.getBean(JdbcTemplate.class);
        UUID owner = UUID.randomUUID();
        jdbc.update("insert into users (id, full_name) values (?, 'Fabricated browser test owner')", owner);
        jdbc.update("""
                insert into properties (
                    id, owner_id, title, description, category, flat_rental_mode, status, city, locality,
                    private_address, latitude, longitude, monthly_rent, security_deposit, bedrooms,
                    whole_flat_available, max_occupants, male_rooms_available, female_rooms_available,
                    shared_rooms_available, max_sharing_per_room
                )
                select gen_random_uuid(), ?, title, 'Fabricated browser test listing', category, rental_mode, 'ACTIVE', city, 'TEST LOCALITY',
                       'Fabricated browser test address', lat, lng, rent, 0, bedrooms,
                       case when rental_mode = 'ENTIRE_FLAT' then true end,
                       case when rental_mode = 'ENTIRE_FLAT' then 4 end,
                       case when rental_mode is distinct from 'ENTIRE_FLAT' then 2 end,
                       case when rental_mode is distinct from 'ENTIRE_FLAT' then 0 end,
                       case when rental_mode is distinct from 'ENTIRE_FLAT' then 0 end,
                       case when rental_mode is distinct from 'ENTIRE_FLAT' then 2 end
                  from (values
                    ('OpenNest test PG in Pune', 'PG_HOSTEL', null, 'PUNE', 18.52, 73.86, 6500, null),
                    ('OpenNest test room in Pune', 'FLAT', 'ROOM', 'PUNE', 18.52, 73.86, 11000, 2),
                    ('OpenNest test entire flat in Pune', 'FLAT', 'ENTIRE_FLAT', 'PUNE', 18.52, 73.86, 25000, 2),
                    ('OpenNest test flat in Bengaluru', 'FLAT', 'ENTIRE_FLAT', 'BENGALURU', 12.97, 77.59, 28000, 3)
                  ) as sample(title, category, rental_mode, city, lat, lng, rent, bedrooms)
                """, owner);
    }

    private Map<String, String> settings() {
        var result = new LinkedHashMap<String, String>();
        result.putAll(Map.of("server.port", URI.create(apiOrigin).getPort() + "", "server.address", "127.0.0.1",
                "OPENNEST_ENVIRONMENT", "DEVELOPMENT", "OPENNEST_BACKEND_ORIGIN", apiOrigin, "OPENNEST_FRONTEND_ORIGIN", primaryUi));
        result.put("DB_HOST", database.getHost());
        result.put("DB_PORT", database.getMappedPort(5432).toString());
        result.put("DB_NAME", database.getDatabaseName());
        result.put("DB_USER", database.getUsername());
        result.put("DB_PASSWORD", database.getPassword());
        result.put("REDIS_HOST", redis.getHost());
        result.put("REDIS_PORT", redis.getMappedPort(6379).toString());
        result.put("REDIS_PASSWORD", "fabricated-browser-cache");
        result.put("OPENNEST_TELEGRAM_AUTH_ENABLED", "true");
        result.put("OPENNEST_GOOGLE_AUTH_ENABLED", "true");
        result.put("OPENNEST_GOOGLE_CLIENT_ID", "fabricated.apps.googleusercontent.com");
        result.put("OPENNEST_GOOGLE_CLIENT_SECRET", UUID.randomUUID().toString());
        result.put("OPENNEST_ADMIN_ACCOUNT_IDS", ADMIN_ACCOUNT.toString());
        result.put("OPENNEST_TELEGRAM_POLLING_ENABLED", "false");
        result.put("OPENNEST_STORAGE_ENABLED", "false");
        result.put("TELEGRAM_BOT_USERNAME", "OpenNestBrowserTestBot");
        result.put("TELEGRAM_BOT_TOKEN", "1234567:AAAAAAAAAAAAAAAAAAAAAAAAAA");
        result.put("TELEGRAM_WEBHOOK_SECRET", "fabricated-browser-webhook-secret-at-least-32");
        result.put("TELEGRAM_OTP_HMAC_KEY", "fabricated-browser-hmac-secret-at-least-32");
        return result;
    }

    private void seedAdmin() {
        String phone = "+910000000003";
        long sender = chats.incrementAndGet();
        senders.put(phone, sender);
        var jdbc = app.getBean(JdbcTemplate.class);
        jdbc.update("insert into users(id,full_name,phone_number,phone_verified_at) values (?,?,?,statement_timestamp())",
                ADMIN_ACCOUNT, "Fabricated admin", phone);
        jdbc.update("insert into contact_verifications(id,user_id,phone_number,telegram_user_id,session_digest) values (?,?,?,?,?)",
                UUID.randomUUID(), ADMIN_ACCOUNT, phone, sender, "a".repeat(64));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BotConfiguration {
        @Bean @Primary ControlledGoogle frontendGoogle(org.springframework.core.env.Environment environment) throws Exception {
            return new ControlledGoogle(environment.getRequiredProperty("OPENNEST_BACKEND_ORIGIN") + "/api/v1/auth/google/callback");
        }
        @Bean @Primary ControlledTelegram frontendControlledTelegram() { return new ControlledTelegram(); }
    }

    static final class ControlledTelegram implements TelegramBot {
        private final Map<Long, String> codes = new ConcurrentHashMap<>();
        public void hint(long chat, TelegramBot.Hint hint) {}
        public void contact(long chat) {}
        public void code(long chat, String code) { codes.put(chat, code); }
        public void checkPolling() {}
        public JsonNode updates(long offset) { return new JsonMapper().createArrayNode(); }
    }
}
