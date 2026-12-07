package dev.rm20.anglersalmanac.AlmanacBook;

import com.melodic.thankmasnet.Db;
import com.melodic.thankmasnet.ThankmasNet;
import dev.rm20.anglersalmanac.Metadata.MinigamePRating;
import dev.rm20.anglersalmanac.api.IAlmanacProvider;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

public class AlmanacDatabase implements IAlmanacProvider {
    private static final Logger LOGGER = Logger.getLogger(AlmanacDatabase.class.getName());
    private static final String MIGRATION_MODULE = "anglersalmanac";
    private static final String MIGRATION_V1 = "db/anglersalmanac/V1__almanac_stats.sql";

    private final Db db;

    public AlmanacDatabase() {
        this(ThankmasNet.get().core().db());
    }

    public AlmanacDatabase(Db db) {
        this.db = db;
        this.db.migrate(MIGRATION_MODULE, AlmanacDatabase.class.getClassLoader(), MIGRATION_V1);
    }

    public void close() {
        // Connection pool lifecycle is managed by ThankmasNet.
    }

    public boolean saveCatch(String uuid, String fishId, boolean isLegendary, MinigamePRating.PerformanceRating rating) {
        return saveCatchAsync(uuid, fishId, isLegendary, rating).join();
    }

    public CompletableFuture<Boolean> saveCatchAsync(String uuid, String fishId, boolean isLegendary, MinigamePRating.PerformanceRating rating) {
        UUID playerUuid = UUID.fromString(uuid);
        int legValue = isLegendary ? 1 : 0;
        return db.transactionAsync(conn -> {
            boolean isFirstTime;
            try (var psCheck = conn.prepareStatement("SELECT 1 FROM aa_catches WHERE player_uuid = ? AND fish_id = ?")) {
                psCheck.setObject(1, playerUuid);
                psCheck.setString(2, fishId);
                try (ResultSet rs = psCheck.executeQuery()) {
                    isFirstTime = !rs.next();
                }
            }

            String playerSql = "INSERT INTO aa_players(uuid, total_catches, legendary_catches) VALUES(?, 1, ?) " +
                    "ON CONFLICT (uuid) DO UPDATE SET " +
                    "total_catches = aa_players.total_catches + 1, " +
                    "legendary_catches = aa_players.legendary_catches + EXCLUDED.legendary_catches";
            try (var psPlayer = conn.prepareStatement(playerSql)) {
                psPlayer.setObject(1, playerUuid);
                psPlayer.setInt(2, legValue);
                psPlayer.executeUpdate();
            }

            String fishCountSql = "INSERT INTO aa_catches(player_uuid, fish_id, count) VALUES(?, ?, 1) " +
                    "ON CONFLICT (player_uuid, fish_id) DO UPDATE SET count = aa_catches.count + 1";
            try (var psFish = conn.prepareStatement(fishCountSql)) {
                psFish.setObject(1, playerUuid);
                psFish.setString(2, fishId);
                psFish.executeUpdate();
            }

            return isFirstTime;
        }).exceptionally(e -> {
            LOGGER.log(Level.SEVERE, "Failed to save player stats for: " + uuid, e);
            return false;
        });
    }

    public PlayerStatsData getPlayerStats(String uuid) {
        UUID playerUuid = UUID.fromString(uuid);
        String sqlTotal = "SELECT total_catches, legendary_catches FROM aa_players WHERE uuid = ?";
        String sqlTop = "SELECT fish_id, count FROM aa_catches WHERE player_uuid = ? ORDER BY count DESC LIMIT 10";
        String sqlAllFish = "SELECT fish_id, count FROM aa_catches WHERE player_uuid = ?";

        try {
            return db.query(conn -> {
                PlayerStatsData data = new PlayerStatsData();
                try (PreparedStatement ps = conn.prepareStatement(sqlTotal)) {
                    ps.setObject(1, playerUuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            data.totalCatches = rs.getInt("total_catches");
                            data.legendaryCount = rs.getInt("legendary_catches");
                        }
                    }
                }

                try (PreparedStatement ps = conn.prepareStatement(sqlTop)) {
                    ps.setObject(1, playerUuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            data.topFish.add(new FishEntry(rs.getString("fish_id"), rs.getInt("count")));
                        }
                    }
                }

                try (PreparedStatement ps = conn.prepareStatement(sqlAllFish)) {
                    ps.setObject(1, playerUuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            data.catchMap.put(rs.getString("fish_id"), rs.getInt("count"));
                        }
                    }
                }

                return data;
            });
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to load player stats for: " + uuid, e);
            return new PlayerStatsData();
        }
    }

    public boolean hasPlayerCaught(String playerUUID, String fishId) {
        UUID uuid = UUID.fromString(playerUUID);
        String sql = "SELECT 1 FROM aa_catches WHERE player_uuid = ? AND fish_id = ? LIMIT 1";
        try {
            return db.query(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setObject(1, uuid);
                    ps.setString(2, fishId);
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next();
                    }
                }
            });
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to check catch status for player: " + playerUUID, e);
            return false;
        }
    }

    public void addFishEntry(String uuid, String fishId) {
        UUID playerUuid = UUID.fromString(uuid);
        String sql = "INSERT INTO aa_catches(player_uuid, fish_id, count) VALUES(?, ?, 0) " +
                "ON CONFLICT (player_uuid, fish_id) DO NOTHING";
        try {
            db.query(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setObject(1, playerUuid);
                    ps.setString(2, fishId);
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to add fish entry for player: " + uuid, e);
        }
    }

    public void removeFishEntry(String uuid, String fishId) {
        UUID playerUuid = UUID.fromString(uuid);
        String sql = fishId.equals("*")
                ? "DELETE FROM aa_catches WHERE player_uuid = ?"
                : "DELETE FROM aa_catches WHERE player_uuid = ? AND fish_id = ?";
        try {
            db.query(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setObject(1, playerUuid);
                    if (!fishId.equals("*")) {
                        ps.setString(2, fishId);
                    }
                    ps.executeUpdate();
                }
                return null;
            });
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to remove fish entry for player: " + uuid + " (Fish: " + fishId + ")", e);
        }
    }

    public Map<String, Integer> getAllFishCounts(String playerUUID) {
        UUID uuid = UUID.fromString(playerUUID);
        String sql = "SELECT fish_id, count FROM aa_catches WHERE player_uuid = ?";
        try {
            return db.query(conn -> {
                Map<String, Integer> counts = new HashMap<>();
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setObject(1, uuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            counts.put(rs.getString("fish_id"), rs.getInt("count"));
                        }
                    }
                }
                return counts;
            });
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Failed to fetch fish counts for player: " + playerUUID, e);
            return new HashMap<>();
        }
    }
}
