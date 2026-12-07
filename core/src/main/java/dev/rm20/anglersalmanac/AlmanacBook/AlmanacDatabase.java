package dev.rm20.anglersalmanac.AlmanacBook;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.rm20.anglersalmanac.Config.DatabaseConfig;
import dev.rm20.anglersalmanac.Metadata.MinigamePRating;
import dev.rm20.anglersalmanac.api.IAlmanacProvider;

import java.io.File;
import java.nio.file.Path;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AlmanacDatabase implements IAlmanacProvider {
    private static final Logger LOGGER = Logger.getLogger(AlmanacDatabase.class.getName());
    private static final String DEFAULT_DB_PATH = "mods/dev.rm20_AnglersAlmanac/Data/almanac.db";

    private final String sqliteDbPath;
    private HikariDataSource dataSource;
    private boolean usingPostgres;

    public AlmanacDatabase() {
        this(DatabaseConfig.loadOrCreate(DatabaseConfig.DEFAULT_DATA_DIR), DEFAULT_DB_PATH);
    }

    public AlmanacDatabase(Path dataDirectory) {
        this(
                DatabaseConfig.loadOrCreate(dataDirectory),
                dataDirectory.resolve("Data").resolve("almanac.db").toString()
        );
    }

    public AlmanacDatabase(DatabaseConfig config, String sqliteDbPath) {
        this.sqliteDbPath = sqliteDbPath;
        init(config != null ? config : new DatabaseConfig());
    }

    private void init(DatabaseConfig config) {
        if (DatabaseConfig.MODE_POSTGRES.equals(config.normalizedStorageMode())) {
            if (config.isPostgresConfigured()) {
                try {
                    this.dataSource = createHikariDataSource(config.postgres);
                    this.usingPostgres = true;
                    createTables();
                    LOGGER.info(
                            "Initialized PostgreSQL storage (" + config.postgres.host + ":" + config.postgres.port + "/" + config.postgres.database + ")"
                    );
                    return;
                } catch (Exception e) {
                    LOGGER.log(Level.SEVERE, "Failed to initialize PostgreSQL storage; falling back to SQLite", e);
                    close();
                }
            } else {
                LOGGER.warning("storageMode is 'postgres' but Postgres connection settings are incomplete; falling back to SQLite");
            }
        }

        this.usingPostgres = false;
        initSqlite();
    }

    private void initSqlite() {
        try {
            Class.forName("org.sqlite.JDBC");
            File dbFile = new File(sqliteDbPath);
            File parentDir = dbFile.getParentFile();
            if (parentDir != null && !parentDir.exists()) {
                if (parentDir.mkdirs()) {
                    LOGGER.info("Created database directory: " + parentDir.getPath());
                }
            }
            createTables();
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("SQLite Driver not found in classpath!", e);
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to initialize database tables", e);
        }
    }

    private static HikariDataSource createHikariDataSource(DatabaseConfig.PostgresConfig pg) {
        HikariConfig hikariConfig = new HikariConfig();
        hikariConfig.setJdbcUrl("jdbc:postgresql://" + pg.host + ":" + pg.port + "/" + pg.database);
        hikariConfig.setDriverClassName("org.postgresql.Driver");
        hikariConfig.setUsername(pg.username);
        hikariConfig.setPassword(pg.password);
        hikariConfig.setPoolName("anglers-almanac-pg");
        int maxPool = Math.max(1, pg.poolSize);
        hikariConfig.setMaximumPoolSize(maxPool);
        hikariConfig.setMinimumIdle(Math.min(2, maxPool));
        hikariConfig.setConnectionTimeout(5000L);
        hikariConfig.setIdleTimeout(300_000L);
        hikariConfig.setMaxLifetime(1_800_000L);
        return new HikariDataSource(hikariConfig);
    }

    public boolean isUsingPostgres() {
        return usingPostgres;
    }

    // Opens a new connection in SQLite mode, or borrows one from HikariCP in Postgres mode.
    private Connection getConnection() throws SQLException {
        if (usingPostgres && dataSource != null) {
            return dataSource.getConnection();
        }
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + sqliteDbPath);
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("PRAGMA journal_mode=WAL;");
            stmt.execute("PRAGMA synchronous=NORMAL;");
            stmt.execute("PRAGMA busy_timeout=5000;"); // Tells threads to wait up to 5s if DB is locked
        }
        return conn;
    }

    public void close() {
        if (dataSource != null) {
            if (!dataSource.isClosed()) {
                dataSource.close();
            }
            dataSource = null;
        }
    }

    private void createTables() throws SQLException {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement()) {

            if (usingPostgres) {
                stmt.execute("CREATE TABLE IF NOT EXISTS RM20_AA_players (" +
                        "uuid VARCHAR(36) PRIMARY KEY, " +
                        "total_catches INT DEFAULT 0, " +
                        "legendary_catches INT DEFAULT 0)");

                stmt.execute("CREATE TABLE IF NOT EXISTS RM20_AA_catches (" +
                        "player_uuid VARCHAR(36), " +
                        "fish_id VARCHAR(255), " +
                        "count INT DEFAULT 0, " +
                        "PRIMARY KEY (player_uuid, fish_id))");
            } else {
                stmt.execute("CREATE TABLE IF NOT EXISTS RM20_AA_players (" +
                        "uuid TEXT PRIMARY KEY, " +
                        "total_catches INTEGER DEFAULT 0, " +
                        "legendary_catches INTEGER DEFAULT 0)");

                stmt.execute("CREATE TABLE IF NOT EXISTS RM20_AA_catches (" +
                        "player_uuid TEXT, " +
                        "fish_id TEXT, " +
                        "count INTEGER DEFAULT 0, " +
                        "PRIMARY KEY (player_uuid, fish_id))");
            }
        }
    }

    public boolean saveCatch(String uuid, String fishId, boolean isLegendary, MinigamePRating.PerformanceRating rating) {
        boolean isFirstTime = false;

        try (Connection conn = getConnection()) {
            boolean prevAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);

            try {
                try (var psCheck = conn.prepareStatement("SELECT 1 FROM RM20_AA_catches WHERE player_uuid = ? AND fish_id = ?")) {
                    psCheck.setString(1, uuid);
                    psCheck.setString(2, fishId);
                    try (ResultSet rs = psCheck.executeQuery()) {
                        isFirstTime = !rs.next();
                    }
                }

                int legValue = isLegendary ? 1 : 0;
                String playerSql = "INSERT INTO RM20_AA_players(uuid, total_catches, legendary_catches) VALUES(?, 1, ?) " +
                        "ON CONFLICT (uuid) DO UPDATE SET " +
                        "total_catches = RM20_AA_players.total_catches + 1, " +
                        "legendary_catches = RM20_AA_players.legendary_catches + EXCLUDED.legendary_catches";
                try (var psPlayer = conn.prepareStatement(playerSql)) {
                    psPlayer.setString(1, uuid);
                    psPlayer.setInt(2, legValue);
                    psPlayer.executeUpdate();
                }

                String fishCountSQL = "INSERT INTO RM20_AA_catches(player_uuid, fish_id, count) VALUES(?, ?, 1) " +
                        "ON CONFLICT (player_uuid, fish_id) DO UPDATE SET count = RM20_AA_catches.count + 1";
                try (var psFish = conn.prepareStatement(fishCountSQL)) {
                    psFish.setString(1, uuid);
                    psFish.setString(2, fishId);
                    psFish.executeUpdate();
                }

                conn.commit();
            } catch (SQLException ex) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    ex.addSuppressed(rollbackEx);
                }
                throw ex; // Re-throw to be caught by the outer block
            } finally {
                try {
                    conn.setAutoCommit(prevAutoCommit);
                } catch (SQLException ignored) {
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to save player stats for: " + uuid, e);
            return false;
        }

        return isFirstTime;
    }

    public PlayerStatsData getPlayerStats(String uuid) {
        PlayerStatsData data = new PlayerStatsData();
        String sqlTotal = "SELECT total_catches, legendary_catches FROM RM20_AA_players WHERE uuid = ?";
        String sqlTop = "SELECT fish_id, count FROM RM20_AA_catches WHERE player_uuid = ? ORDER BY count DESC LIMIT 10";
        String sqlAllFish = "SELECT fish_id, count FROM RM20_AA_catches WHERE player_uuid = ?";

        try (Connection conn = getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(sqlTotal)) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.totalCatches = rs.getInt("total_catches");
                        data.legendaryCount = rs.getInt("legendary_catches");
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(sqlTop)) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.topFish.add(new FishEntry(rs.getString("fish_id"), rs.getInt("count")));
                    }
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(sqlAllFish)) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.catchMap.put(rs.getString("fish_id"), rs.getInt("count"));
                    }
                }
            }

        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to load player stats for: " + uuid, e);
        }

        return data;
    }

    public boolean hasPlayerCaught(String playerUUID, String fishId) {
        String sql = "SELECT 1 FROM RM20_AA_catches WHERE player_uuid = ? AND fish_id = ? LIMIT 1";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, playerUUID);
            ps.setString(2, fishId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to check catch status for player: " + playerUUID, e);
            return false;
        }
    }

    public void addFishEntry(String uuid, String fishId) {
        String sql = "INSERT INTO RM20_AA_catches(player_uuid, fish_id, count) VALUES(?, ?, 0) " +
                "ON CONFLICT(player_uuid, fish_id) DO NOTHING";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid);
            ps.setString(2, fishId);
            ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to add fish entry for player: " + uuid, e);
        }
    }

    public void removeFishEntry(String uuid, String fishId) {
        String sql = fishId.equals("*")
                ? "DELETE FROM RM20_AA_catches WHERE player_uuid = ?"
                : "DELETE FROM RM20_AA_catches WHERE player_uuid = ? AND fish_id = ?";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid);
            if (!fishId.equals("*")) {
                ps.setString(2, fishId);
            }
            ps.executeUpdate();
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to remove fish entry for player: " + uuid + " (Fish: " + fishId + ")", e);
        }
    }

    public Map<String, Integer> getAllFishCounts(String playerUUID) {
        Map<String, Integer> counts = new HashMap<>();
        String sql = "SELECT fish_id, count FROM RM20_AA_catches WHERE player_uuid = ?";

        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, playerUUID);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    counts.put(rs.getString("fish_id"), rs.getInt("count"));
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, "Failed to fetch fish counts for player: " + playerUUID, e);
        }

        return counts;
    }
}