package dev.rm20.anglersalmanac.AlmanacBook;

import com.melodic.thankmasnet.NetConfig;
import com.melodic.thankmasnet.NetCore;
import dev.rm20.anglersalmanac.Metadata.MinigamePRating;
import dev.rm20.anglersalmanac.api.IAlmanacProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class AlmanacDatabaseIT {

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
                "jdbc:postgresql://127.0.0.1:5432/thankmas_test",
                "thankmas",
                "thankmas",
                2,
                "redis://127.0.0.1:6379",
                null,
                0
        ));
    }

    @BeforeEach
    void requireServices() {
        assumeTrue(reachable(5432) && reachable(6379), "Postgres and Redis must be running");
        try (var conn = java.sql.DriverManager.getConnection(
                "jdbc:postgresql://127.0.0.1:5432/thankmas_test", "thankmas", "thankmas")) {
            assumeTrue(conn.isValid(1), "thankmas_test database must be accessible");
        } catch (Exception e) {
            assumeTrue(false, "thankmas_test database is not accessible: " + e.getMessage());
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
