package in.opennest.common.internal.configuration;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

record DeploymentProperties(RuntimeEnvironment environment, DataMode dataMode, Features features,
                            Stores primary) {

    enum RuntimeEnvironment { DEVELOPMENT, PRODUCTION }

    enum DataMode { PRIMARY, SANDBOX }

    Stores validatedStores() {
        require(environment != null && dataMode != null && features != null
                && primary != null, "Deployment settings are incomplete");
        require(primary.database() != null && primary.redis() != null, "Datastore settings are incomplete");

        boolean production = environment == RuntimeEnvironment.PRODUCTION;
        require(dataMode == DataMode.PRIMARY, "OpenNest requires PRIMARY data mode");
        require(!production || !features.developmentAuth(), "Production forbids development authentication");
        require(!features.hasDemoOperations(), "OpenNest forbids retired demo operations");

        primary.database().validate();
        primary.redis().validate();
        if (production) {
            require(present(primary.redis().password()), "Production requires a Redis password");
        }
        return primary;
    }

    record Features(boolean developmentAuth, boolean personaSwitching, boolean demoReset, boolean demoTelemetry) {

        boolean hasDemoOperations() {
            return personaSwitching || demoReset || demoTelemetry;
        }
    }

    record Stores(Database database, Redis redis) {

        @Override
        public String toString() {
            return "Stores[redacted]";
        }
    }

    record Database(String host, int port, String name, String username, String password, String sslRootCert) {

        void validate() {
            validateEndpoint(host, port);
            require(present(name) && name.matches("[A-Za-z0-9_-]+"), "Database name is invalid");
            require(present(username), "Active database username is required");
            require(present(password), "Active database password is required");
            if (sslRootCert != null && !sslRootCert.isEmpty()) {
                String message = "PostgreSQL CA certificate must be a readable file at an absolute path";
                try {
                    Path certificate = Path.of(sslRootCert);
                    require(certificate.isAbsolute() && Files.isRegularFile(certificate) && Files.isReadable(certificate), message);
                } catch (InvalidPathException exception) {
                    throw new IllegalStateException(message);
                }
            }
        }

        String jdbcUrl() {
            try {
                String url = "jdbc:" + new URI("postgresql", null, host, port, "/" + name, null, null).toASCIIString();
                if (!present(sslRootCert)) return url;
                return url + "?sslmode=verify-full&sslrootcert=" + URLEncoder.encode(sslRootCert, StandardCharsets.UTF_8);
            } catch (URISyntaxException exception) {
                throw new IllegalStateException("Database endpoint is invalid");
            }
        }

        @Override
        public String toString() {
            return "Database[redacted]";
        }
    }

    record Redis(String host, int port, String username, String password) {

        void validate() {
            validateEndpoint(host, port);
            require(!present(username) || present(password), "Redis username requires a password");
        }

        @Override
        public String toString() {
            return "Redis[redacted]";
        }
    }

    private static void validateEndpoint(String host, int port) {
        require(present(host) && host.equals(host.trim()), "Datastore host is invalid");
        require(port >= 1 && port <= 65535, "Datastore port must be between 1 and 65535");
        try {
            require(new URI(null, null, host, port, null, null, null).getHost() != null,
                    "Datastore host is invalid");
        } catch (URISyntaxException exception) {
            throw new IllegalStateException("Datastore host is invalid");
        }
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean valid, String message) {
        if (!valid) {
            throw new IllegalStateException(message);
        }
    }
}
