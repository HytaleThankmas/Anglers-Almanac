package dev.rm20.anglersalmanac.Config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Database configuration stored in {@code mods/dev.rm20_AnglersAlmanac/database.json}.
 */
public class DatabaseConfig {
    private static final Logger LOGGER = Logger.getLogger(DatabaseConfig.class.getName());
    public static final String MODE_SQLITE = "sqlite";
    public static final String MODE_POSTGRES = "postgres";
    public static final String CONFIG_FILE_NAME = "database.json";
    public static final Path DEFAULT_DATA_DIR = Path.of("mods", "dev.rm20_AnglersAlmanac");

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public String storageMode = MODE_SQLITE;
    public PostgresConfig postgres = new PostgresConfig();

    public DatabaseConfig() {
    }

    public DatabaseConfig(String storageMode, PostgresConfig postgres) {
        this.storageMode = storageMode;
        this.postgres = postgres != null ? postgres : new PostgresConfig();
    }

    public String normalizedStorageMode() {
        return MODE_POSTGRES.equalsIgnoreCase(storageMode != null ? storageMode.trim() : "")
                ? MODE_POSTGRES
                : MODE_SQLITE;
    }

    public boolean isPostgresConfigured() {
        if (!MODE_POSTGRES.equals(normalizedStorageMode()) || postgres == null) {
            return false;
        }
        return postgres.host != null && !postgres.host.isBlank()
                && postgres.port >= 1 && postgres.port <= 65535
                && postgres.database != null && !postgres.database.isBlank()
                && postgres.username != null && !postgres.username.isBlank();
    }

    public static DatabaseConfig loadOrCreate(Path dataDirectory) {
        Path dir = dataDirectory != null ? dataDirectory : DEFAULT_DATA_DIR;
        Path configFile = dir.resolve(CONFIG_FILE_NAME);
        try {
            Files.createDirectories(dir);
            if (!Files.exists(configFile)) {
                DatabaseConfig defaults = new DatabaseConfig();
                Files.writeString(configFile, GSON.toJson(defaults) + "\n", StandardCharsets.UTF_8);
                return defaults;
            }
            String raw = Files.readString(configFile, StandardCharsets.UTF_8);
            DatabaseConfig parsed = GSON.fromJson(raw, DatabaseConfig.class);
            return parsed != null ? sanitize(parsed) : new DatabaseConfig();
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Failed to load database.json; defaulting to sqlite", e);
            return new DatabaseConfig();
        }
    }

    private static DatabaseConfig sanitize(DatabaseConfig raw) {
        String mode = raw.storageMode != null && !raw.storageMode.isBlank()
                ? raw.storageMode.trim()
                : MODE_SQLITE;
        PostgresConfig rawPg = raw.postgres != null ? raw.postgres : new PostgresConfig();
        PostgresConfig sanitizedPg = new PostgresConfig(
                rawPg.host != null ? rawPg.host.trim() : "localhost",
                (rawPg.port >= 1 && rawPg.port <= 65535) ? rawPg.port : 5432,
                rawPg.database != null ? rawPg.database.trim() : "",
                rawPg.username != null ? rawPg.username.trim() : "",
                rawPg.password != null ? rawPg.password : "",
                rawPg.poolSize >= 1 ? rawPg.poolSize : 10
        );
        return new DatabaseConfig(mode, sanitizedPg);
    }

    /** Connection settings for PostgreSQL storage. */
    public static class PostgresConfig {
        public String host = "localhost";
        public int port = 5432;
        public String database = "";
        public String username = "";
        public String password = "";
        public int poolSize = 10;

        public PostgresConfig() {
        }

        public PostgresConfig(String host, int port, String database, String username, String password, int poolSize) {
            this.host = host;
            this.port = port;
            this.database = database;
            this.username = username;
            this.password = password;
            this.poolSize = poolSize;
        }
    }
}
