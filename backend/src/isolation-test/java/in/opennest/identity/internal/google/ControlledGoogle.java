package in.opennest.identity.internal.google;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

public final class ControlledGoogle extends GoogleClient implements AutoCloseable {
    private static final String CLIENT = "fabricated.apps.googleusercontent.com";
    private final String redirect;
    private record Grant(String challenge, String token) {}
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();
    private final HttpServer server;
    private final RSAKey key = new RSAKeyGenerator(2048).keyID("test").generate();

    public ControlledGoogle() throws Exception {
        this("https://api.opennest.example.invalid/api/v1/auth/google/callback");
    }

    public ControlledGoogle(String redirect) throws Exception {
        this(redirect, HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
    }

    private ControlledGoogle(String redirect, HttpServer http) throws Exception {
        super(CLIENT, UUID.randomUUID().toString(), redirect, origin(http) + "/token", origin(http) + "/keys");
        this.redirect = redirect;
        server = http;
        server.createContext("/keys", exchange -> {
            byte[] body = new JsonMapper().writeValueAsBytes(Map.of("keys", List.of(key.toPublicJWK().toJSONObject())));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.createContext("/token", exchange -> {
            try (exchange) {
                var fields = parse(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                var grant = grants.remove(fields.get("code"));
                String challenge;
                try {
                    challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                            .digest(fields.get("code_verifier").getBytes(StandardCharsets.US_ASCII)));
                } catch (Exception failure) { throw new IllegalStateException(); }
                if (grant == null || !grant.challenge.equals(challenge) || !CLIENT.equals(fields.get("client_id"))
                        || !redirect.equals(fields.get("redirect_uri"))) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                byte[] body = new JsonMapper().writeValueAsBytes(Map.of("access_token", UUID.randomUUID().toString(),
                        "token_type", "Bearer", "expires_in", 300, "id_token", grant.token));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
    }

    private static String origin(HttpServer server) { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    private static Map<String, String> parse(String query) {
        var fields = new HashMap<String, String>();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            fields.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return fields;
    }

    public String callback(String url, String subject, String fault) throws Exception {
        var fields = parse(URI.create(url).getRawQuery());
        if (!url.startsWith("https://accounts.google.com/o/oauth2/v2/auth?") || !"openid".equals(fields.get("scope"))
                || !"S256".equals(fields.get("code_challenge_method")) || !"select_account".equals(fields.get("prompt")))
            throw new AssertionError("Incorrect Google authorization request");
        var claims = new JWTClaimsSet.Builder().issuer(fault.equals("issuer") ? "https://invalid.example" : "https://accounts.google.com")
                .audience(fault.equals("audience") ? "other" : CLIENT).subject(subject)
                .claim("nonce", fault.equals("nonce") ? "wrong" : fields.get("nonce"))
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(fault.equals("expired") ? -120 : 300))).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
        jwt.sign(new RSASSASigner(fault.equals("signature") ? new RSAKeyGenerator(2048).generate() : key));
        String code = UUID.randomUUID().toString();
        grants.put(code, new Grant(fields.get("code_challenge"), jwt.serialize()));
        return "/api/v1/auth/google/callback?state=" + fields.get("state") + "&code=" + code;
    }

    @Override public void close() { server.stop(0); }
}
