package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.model.Product;
import com.inventory.model.StockNotification;
import com.inventory.service.StockAlertService;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

public class StockNotificationDao {
    @FunctionalInterface
    public interface ConnectionProvider {
        Connection get() throws SQLException;
    }

    private final ConnectionProvider connections;

    public StockNotificationDao() {
        this(Database::get);
    }

    public StockNotificationDao(ConnectionProvider connections) {
        this.connections = connections;
    }

    public synchronized void synchronize(List<Product> products) {
        try (Connection c = connections.get()) {
            c.setAutoCommit(false);
            try {
                for (Product product : products) synchronizeProduct(c, product);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to synchronize stock alerts", e);
        }
    }

    private void synchronizeProduct(Connection c, Product product) throws SQLException {
        String status = StockAlertService.statusFor(product.getQuantity(), product.getReorderLevel());
        if (status == null) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE stock_notifications SET active=FALSE, updated_at=? WHERE product_id=? AND active=TRUE")) {
                ps.setTimestamp(1, Timestamp.from(Instant.now()));
                ps.setInt(2, product.getId());
                ps.executeUpdate();
            }
            return;
        }

        boolean found = false;
        boolean changed = false;
        boolean read = false;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT quantity,minimum_stock,status,is_read,active FROM stock_notifications WHERE product_id=? FOR UPDATE")) {
            ps.setInt(1, product.getId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    found = true;
                    changed = !rs.getBoolean("active")
                        || rs.getInt("quantity") != product.getQuantity()
                        || rs.getInt("minimum_stock") != product.getReorderLevel()
                        || !status.equals(rs.getString("status"));
                    read = !changed && rs.getBoolean("is_read");
                }
            }
        }

        Timestamp updatedAt = Timestamp.from(Instant.now());
        if (found) {
            String sql = "UPDATE stock_notifications SET quantity=?,minimum_stock=?,status=?,is_read=?,active=TRUE," +
                "updated_at=CASE WHEN ? THEN ? ELSE updated_at END WHERE product_id=?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setInt(1, product.getQuantity());
                ps.setInt(2, product.getReorderLevel());
                ps.setString(3, status);
                ps.setBoolean(4, read);
                ps.setBoolean(5, changed);
                ps.setTimestamp(6, updatedAt);
                ps.setInt(7, product.getId());
                ps.executeUpdate();
            }
        } else {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO stock_notifications(product_id,quantity,minimum_stock,status,is_read,active,updated_at) " +
                    "VALUES(?,?,?,?,FALSE,TRUE,?)")) {
                ps.setInt(1, product.getId());
                ps.setInt(2, product.getQuantity());
                ps.setInt(3, product.getReorderLevel());
                ps.setString(4, status);
                ps.setTimestamp(5, updatedAt);
                ps.executeUpdate();
            }
        }
    }

    public List<StockNotification> findActive() {
        String sql = "SELECT n.id,n.product_id,p.name,n.quantity,n.minimum_stock,n.status,n.is_read,n.updated_at " +
            "FROM stock_notifications n JOIN products p ON p.id=n.product_id WHERE n.active=TRUE " +
            "ORDER BY CASE n.status WHEN 'Out of Stock' THEN 0 WHEN 'Critical Stock' THEN 1 ELSE 2 END," +
            "n.quantity ASC,p.name";
        List<StockNotification> notifications = new ArrayList<>();
        try (Connection c = connections.get(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) {
                notifications.add(new StockNotification(rs.getLong("id"), rs.getInt("product_id"),
                    rs.getString("name"), rs.getInt("quantity"), rs.getInt("minimum_stock"),
                    rs.getString("status"), rs.getBoolean("is_read"), rs.getTimestamp("updated_at").toInstant().toString()));
            }
            return notifications;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load stock alerts", e);
        }
    }

    public void markRead(long id) {
        if (id <= 0) throw new InventoryException("A valid stock alert ID is required");
        try (Connection c = connections.get(); PreparedStatement ps = c.prepareStatement(
                "UPDATE stock_notifications SET is_read=TRUE WHERE id=? AND active=TRUE")) {
            ps.setLong(1, id);
            if (ps.executeUpdate() == 0) throw new InventoryException("Active stock alert not found");
        } catch (SQLException e) {
            throw new InventoryException("Failed to mark stock alert as read", e);
        }
    }
}
