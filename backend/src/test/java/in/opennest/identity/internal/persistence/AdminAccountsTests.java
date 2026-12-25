package in.opennest.identity.internal.persistence;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminAccountsTests {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MockEnvironment environment = new MockEnvironment();

    @Test void grantsNoAccessWithAnEmptyAllowlist() {
        assertThat(new AdminAccounts(jdbc, environment).includes(UUID.randomUUID())).isFalse();
        verifyNoInteractions(jdbc);
    }

    @Test void supportsMoreThanOneVerifiedAdmin() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var third = UUID.randomUUID();
        environment.setProperty("OPENNEST_ADMIN_ACCOUNT_IDS", first + ", " + second + ", " + third);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(first))).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(second))).thenReturn(true);
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(third))).thenReturn(false);

        var admins = new AdminAccounts(jdbc, environment);
        assertThat(admins.includes(first)).isTrue();
        assertThat(admins.includes(second)).isTrue();
        assertThat(admins.includes(third)).isFalse();
        assertThat(admins.includes(UUID.randomUUID())).isFalse();
    }

    @Test void rejectsMalformedSettingsWithoutEchoingTheirValue() {
        environment.setProperty("OPENNEST_ADMIN_ACCOUNT_IDS", "fabricated-invalid-value");
        assertThatThrownBy(() -> new AdminAccounts(jdbc, environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("OPENNEST_ADMIN_ACCOUNT_IDS must contain comma-separated OpenNest account UUIDs")
                .hasNoCause();
        verifyNoInteractions(jdbc);
    }
}
