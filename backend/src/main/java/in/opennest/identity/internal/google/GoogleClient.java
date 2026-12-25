package in.opennest.identity.internal.google;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import in.opennest.identity.internal.configuration.IdentitySettings;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.crypto.keygen.Base64StringKeyGenerator;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;

@Component
@ConditionalOnProperty(name = "OPENNEST_GOOGLE_AUTH_ENABLED", havingValue = "true")
public class GoogleClient {
    private final ClientRegistration client;
    private final NimbusJwtDecoder decoder;
    private final RestClientAuthorizationCodeTokenResponseClient tokens = new RestClientAuthorizationCodeTokenResponseClient();
    private final Base64StringKeyGenerator random = new Base64StringKeyGenerator(Base64.getUrlEncoder().withoutPadding(), 32);

    @Autowired
    public GoogleClient(Environment environment) {
        this(environment.getRequiredProperty("OPENNEST_GOOGLE_CLIENT_ID"),
                environment.getRequiredProperty("OPENNEST_GOOGLE_CLIENT_SECRET"),
                IdentitySettings.read(environment).primary().backendOrigin() + "/api/v1/auth/google/callback",
                "https://oauth2.googleapis.com/token", "https://www.googleapis.com/oauth2/v3/certs");
    }

    GoogleClient(String id, String secret, String callback, String tokenUri, String jwksUri) {
        client = ClientRegistration.withRegistrationId("google").clientId(id).clientSecret(secret)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .redirectUri(callback).tokenUri(tokenUri).scope("openid").build();
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(6));
        tokens.setRestClient(RestClient.builder().requestFactory(requests).configureMessageConverters(
                converters -> converters.disableDefaults()
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter())).build());
        decoder = NimbusJwtDecoder.withJwkSetUri(jwksUri).restOperations(new RestTemplate(requests)).build();
    }

    public OAuth2AuthorizationRequest start() {
        var builder = OAuth2AuthorizationRequest.authorizationCode()
                .clientId(client.getClientId()).authorizationUri(client.getProviderDetails().getAuthorizationUri())
                .redirectUri(client.getRedirectUri()).scopes(client.getScopes()).state(random.generateKey())
                .additionalParameters(Map.of("nonce", random.generateKey(), "prompt", "select_account"));
        OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
        return builder.build();
    }

    public String subject(OAuth2AuthorizationRequest request, String code) {
        var response = OAuth2AuthorizationResponse.success(code).redirectUri(client.getRedirectUri())
                .state(request.getState()).build();
        var grant = new OAuth2AuthorizationCodeGrantRequest(client, new OAuth2AuthorizationExchange(request, response));
        var result = tokens.getTokenResponse(grant);
        if (!(result.getAdditionalParameters().get("id_token") instanceof String token)) throw new IllegalArgumentException();
        var jwt = decoder.decode(token);
        var now = Instant.now();
        if (!List.of("https://accounts.google.com", "accounts.google.com").contains(jwt.getClaimAsString("iss"))
                || !List.of(client.getClientId()).equals(jwt.getAudience())
                || jwt.hasClaim("azp") && !client.getClientId().equals(jwt.getClaimAsString("azp"))
                || jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(now)
                || jwt.getIssuedAt() == null || jwt.getIssuedAt().isAfter(now.plusSeconds(60))
                || !request.getAdditionalParameters().get("nonce").equals(jwt.getClaimAsString("nonce"))
                || jwt.getSubject() == null || !jwt.getSubject().matches("[!-~]{1,255}")) throw new IllegalArgumentException();
        return jwt.getSubject();
    }
}
