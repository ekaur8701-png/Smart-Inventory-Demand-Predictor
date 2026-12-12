package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.model.Restock;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class RestockDao {
    public Restock create(int productId, int supplierId, int quantity, double unitCost, LocalDate restockDate) {
        double totalCost = unitCost * quantity;
        if (!Double.isFinite(totalCost)) throw new InventoryException("Restock cost is outside the supported range");
        String sql = "INSERT INTO restocks(product_id,supplier_id,quantity,unit_cost,total_cost,restock_date,status,created_at) " +
            "VALUES(?,?,?,?,?,?,'PENDING',?)";
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setInt(1, productId);
            ps.setInt(2, supplierId);
            ps.setInt(3, quantity);
            ps.setDouble(4, unitCost);
            ps.setDouble(5, totalCost);
            ps.setDate(6, Date.valueOf(restockDate));
            ps.setTimestamp(7, Timestamp.valueOf(LocalDateTime.now()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new InventoryException("Could not retrieve restock ID");
                return findById(c, keys.getLong(1));
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to create restock record", e);
        }
    }

    public Restock receive(long restockId) {
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                int productId;
                int quantity;
                double unitCost;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT product_id,quantity,unit_cost,status FROM restocks WHERE id=? FOR UPDATE")) {
                    ps.setLong(1, restockId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new InventoryException("Restock record not found");
                        if (!"PENDING".equals(rs.getString("status"))) {
                            throw new InventoryException("This restock has already been received");
                        }
                        productId = rs.getInt("product_id");
                        quantity = rs.getInt("quantity");
                        unitCost = rs.getDouble("unit_cost");
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE products SET quantity=quantity+?,purchase_price=? WHERE id=? AND quantity<=?")) {
                    ps.setInt(1, quantity);
                    ps.setDouble(2, unitCost);
                    ps.setInt(3, productId);
                    ps.setInt(4, Integer.MAX_VALUE - quantity);
                    if (ps.executeUpdate() != 1) {
                        throw new InventoryException("Product stock could not be updated; quantity may exceed the supported limit");
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE restocks SET status='RECEIVED',received_at=? WHERE id=? AND status='PENDING'")) {
                    ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now()));
                    ps.setLong(2, restockId);
                    if (ps.executeUpdate() != 1) throw new InventoryException("Restock status changed; reload and retry");
                }
                c.commit();
                return findById(c, restockId);
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to receive restock", e);
        }
    }

    public List<Restock> findAll(String status, Integer supplierId) {
        StringBuilder sql = new StringBuilder(selectSql()).append(" WHERE 1=1");
        List<Object> parameters = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            sql.append(" AND r.status=?");
            parameters.add(status);
        }
        if (supplierId != null) {
            sql.append(" AND r.supplier_id=?");
            parameters.add(supplierId);
        }
        sql.append(" ORDER BY r.created_at DESC,r.id DESC");
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < parameters.size(); i++) ps.setObject(i + 1, parameters.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                List<Restock> rows = new ArrayList<>();
                while (rs.next()) rows.add(map(rs));
                return rows;
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to load restock history", e);
        }
    }

    private Restock findById(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(selectSql() + " WHERE r.id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new InventoryException("Restock record not found");
                return map(rs);
            }
        }
    }

    private String selectSql() {
        return "SELECT r.id,r.product_id,p.name AS product_name,r.supplier_id,s.name AS supplier_name," +
            "r.quantity,r.unit_cost,r.total_cost,r.restock_date,r.status,r.created_at,r.received_at " +
            "FROM restocks r JOIN products p ON p.id=r.product_id JOIN suppliers s ON s.id=r.supplier_id";
    }

    private Restock map(ResultSet rs) throws SQLException {
        Timestamp receivedAt = rs.getTimestamp("received_at");
        return new Restock(rs.getLong("id"), rs.getInt("product_id"), rs.getString("product_name"),
            rs.getInt("supplier_id"), rs.getString("supplier_name"), rs.getInt("quantity"),
            rs.getDouble("unit_cost"), rs.getDouble("total_cost"), rs.getDate("restock_date").toString(),
            rs.getString("status"), rs.getTimestamp("created_at").toString(),
            receivedAt == null ? null : receivedAt.toString());
    }
}
