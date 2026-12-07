package dev.rm20.anglersalmanac.AlmanacBook;

import com.melodic.thankmasnet.NetConfig;
import com.melodic.thankmasnet.NetCore;
import dev.rm20.anglersalmanac.Metadata.MinigamePRating;
import dev.rm20.anglersalmanac.api.IAlmanacProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.DriverManager;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AlmanacDatabaseIT {

    private static final java.util.Map<String, String> DOT_ENV = loadDotEnv();

    private static java.util.Map<String, String> loadDotEnv() {
        var map = new java.util.HashMap<String, String>();
        var dir = java.nio.file.Path.of("").toAbsolutePath();
        while (dir != null) {
            var envFile = dir.resolve(".env");
            if (java.nio.file.Files.isRegularFile(envFile)) {
                try {
                    for (String line : java.nio.file.Files.readAllLines(envFile)) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                        int eq = trimmed.indexOf('=');
                        if (eq > 0) {
                            map.put(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim());
                        }
                    }
                } catch (Exception ignored) {
                }
                break;
            }
            dir = dir.getParent();
        }
        return map;
    }

    private static String envOrDefault(String key, String fallback) {
        String val = System.getenv(key);
        if (val != null && !val.isBlank()) return val;
        String dotVal = DOT_ENV.get(key);
        return (dotVal != null && !dotVal.isBlank()) ? dotVal : fallback;
    }

    private static final String PG_URL = envOrDefault("THANKMAS_TEST_POSTGRES_URL", "jdbc:postgresql://127.0.0.1:5432/hytale");
    private static final String PG_USER = envOrDefault("THANKMAS_TEST_POSTGRES_USER", "hytale");
    private static final String PG_PASS = envOrDefault("THANKMAS_TEST_POSTGRES_PASSWORD", "");
    private static final String REDIS_URL = envOrDefault("THANKMAS_TEST_REDIS_URL", "redis://127.0.0.1:6379");

    private static boolean reachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static NetCore server(String id, String environment) {
        return new NetCore(new NetConfig(
                id,
                environment,
                PG_URL,
                PG_USER,
                PG_PASS,
                2,
                REDIS_URL,
                null,
                0
        ));
    }

    @BeforeEach
    void requireServices() {
        assumeTrue(reachable(5432) && reachable(6379), "Postgres and Redis must be running");
        try (var conn = DriverManager.getConnection(PG_URL, PG_USER, PG_PASS)) {
            assumeTrue(conn.isValid(1), "Postgres test database must be accessible");
        } catch (Exception e) {
            assumeTrue(false, "Postgres test database is not accessible: " + e.getMessage());
        }
    }

    @Test
    void catchesAndStatsSyncAcrossServers() {
        String environment = "test-" + UUID.randomUUID();
        try (NetCore serverA = server("a", environment);
             NetCore serverB = server("b", environment)) {

            AlmanacDatabase dbA = new AlmanacDatabase(serverA.db());
            AlmanacDatabase dbB = new AlmanacDatabase(serverB.db());

            String uuid = UUID.randomUUID().toString();
            assertFalse(dbB.hasPlayerCaught(uuid, "trout"));

            assertTrue(dbA.saveCatch(uuid, "trout", false, MinigamePRating.PerformanceRating.GREAT));
            assertFalse(dbA.saveCatch(uuid, "trout", true, MinigamePRating.PerformanceRating.PERFECT));
            assertTrue(dbB.hasPlayerCaught(uuid, "trout"));

            IAlmanacProvider.PlayerStatsData stats = dbB.getPlayerStats(uuid);
            assertEquals(2, stats.totalCatches);
            assertEquals(1, stats.legendaryCount);
            assertEquals(2, stats.catchMap.get("trout"));

            dbA.addFishEntry(uuid, "salmon");
            Map<String, Integer> counts = dbB.getAllFishCounts(uuid);
            assertEquals(2, counts.get("trout"));
            assertEquals(0, counts.get("salmon"));

            dbA.removeFishEntry(uuid, "salmon");
            assertFalse(dbB.hasPlayerCaught(uuid, "salmon"));

            dbA.removeFishEntry(uuid, "*");
            assertTrue(dbB.getAllFishCounts(uuid).isEmpty());
        }
    }
}
