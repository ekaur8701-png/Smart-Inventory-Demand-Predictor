package com.inventory.db;

import com.inventory.exception.InventoryException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BusinessSettingsDao {
    public static final List<String> KEYS = List.of("shopName", "phone", "email", "address", "openingHours");

    public Map<String, String> findAll() {
        Map<String, String> settings = new LinkedHashMap<>();
        KEYS.forEach(key -> settings.put(key, ""));
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("SELECT setting_key,setting_value FROM business_settings");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                if (settings.containsKey(rs.getString(1))) settings.put(rs.getString(1), rs.getString(2));
            }
            return settings;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load business settings", e);
        }
    }

    public Map<String, String> save(Map<String, String> values) {
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try (PreparedStatement update = c.prepareStatement(
                    "UPDATE business_settings SET setting_value=? WHERE setting_key=?");
                 PreparedStatement insert = c.prepareStatement(
                    "INSERT INTO business_settings(setting_key,setting_value) VALUES(?,?)")) {
                for (String key : KEYS) {
                    update.setString(1, values.get(key));
                    update.setString(2, key);
                    if (update.executeUpdate() == 0) {
                        insert.setString(1, key);
                        insert.setString(2, values.get(key));
                        insert.executeUpdate();
                    }
                }
                c.commit();
                return findAll();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to save business settings", e);
        }
    }
}
