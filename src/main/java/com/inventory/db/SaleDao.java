package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.model.Sale;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

public class SaleDao {
    public record Summary(long entries, long units, double revenue) {}

    public Sale recordSale(int productId, int qty, LocalDate date) {
        if (productId <= 0 || qty <= 0 || date == null) throw new InventoryException("A product and positive sale quantity are required");
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                String name;
                double price;
                int available;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT name,price,quantity FROM products WHERE id=? FOR UPDATE")) {
                    ps.setInt(1, productId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new InventoryException("Product not found: " + productId);
                        name = rs.getString("name");
                        price = rs.getDouble("price");
                        available = rs.getInt("quantity");
                    }
                }
                if (qty > available) throw new com.inventory.exception.OutOfStockException(name, available, qty);
                double total = qty * price;
                if (!Double.isFinite(total)) throw new InventoryException("Sale total exceeds the supported range");
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE products SET quantity=quantity-? WHERE id=? AND quantity>=?")) {
                    ps.setInt(1, qty);
                    ps.setInt(2, productId);
                    ps.setInt(3, qty);
                    if (ps.executeUpdate() != 1) throw new InventoryException("Stock changed while recording the sale; retry");
                }
                long saleId;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO sales(product_id,quantity,total,sale_date) VALUES(?,?,?,?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setInt(1, productId);
                    ps.setInt(2, qty);
                    ps.setDouble(3, total);
                    ps.setDate(4, Date.valueOf(date));
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new InventoryException("Could not retrieve sale ID");
                        saleId = keys.getLong(1);
                    }
                }
                c.commit();
                return new Sale((int) saleId, productId, name, qty, total, date.toString());
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to record sale", e);
        }
    }

    public void insert(int productId, int qty, double total, LocalDate date) {
        String sql = "INSERT INTO sales(product_id,quantity,total,sale_date) VALUES(?,?,?,?)";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, productId); ps.setInt(2, qty); ps.setDouble(3, total); ps.setDate(4, Date.valueOf(date));
            ps.executeUpdate();
        } catch (SQLException e) { throw new InventoryException("Failed to record sale", e); }
    }

    public List<Sale> recent(int limit) {
        String sql = "SELECT s.id, s.product_id, p.name, s.quantity, s.total, s.sale_date FROM sales s " +
                     "JOIN products p ON p.id = s.product_id WHERE (s.order_id IS NULL OR EXISTS " +
                     "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')) ORDER BY s.id DESC LIMIT ?";
        List<Sale> list = new ArrayList<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(new Sale(rs.getInt(1), rs.getInt(2), rs.getString(3),
                        rs.getInt(4), rs.getDouble(5), rs.getDate(6).toString()));
            }
            return list;
        } catch (SQLException e) { throw new InventoryException("Failed to load sales", e); }
    }

    public List<Sale> all() {
        String sql = "SELECT s.id, s.product_id, p.name, s.quantity, s.total, s.sale_date FROM sales s " +
                     "JOIN products p ON p.id = s.product_id WHERE (s.order_id IS NULL OR EXISTS " +
                     "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')) ORDER BY s.id DESC";
        List<Sale> list = new ArrayList<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) list.add(new Sale(rs.getInt(1), rs.getInt(2), rs.getString(3),
                rs.getInt(4), rs.getDouble(5), rs.getDate(6).toString()));
            return list;
        } catch (SQLException e) { throw new InventoryException("Failed to load all sales", e); }
    }

    public Map<LocalDate, Long> dailyUnitsByProduct(int productId, LocalDate fromInclusive, LocalDate toExclusive) {
        if (productId <= 0 || fromInclusive == null || toExclusive == null
                || !fromInclusive.isBefore(toExclusive)) {
            throw new InventoryException("A valid product and sales date range are required");
        }
        String sql = "SELECT s.sale_date, SUM(s.quantity) FROM sales s WHERE s.product_id=? " +
            "AND s.sale_date>=? AND s.sale_date<? AND (s.order_id IS NULL OR EXISTS " +
            "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')) " +
            "GROUP BY s.sale_date ORDER BY s.sale_date";
        Map<LocalDate, Long> out = new LinkedHashMap<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, productId);
            ps.setDate(2, Date.valueOf(fromInclusive));
            ps.setDate(3, Date.valueOf(toExclusive));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getDate(1).toLocalDate(), rs.getLong(2));
            }
            return out;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load product sales history", e);
        }
    }

    public Summary summary(LocalDate fromInclusive, LocalDate toExclusive) {
        if (fromInclusive == null || toExclusive == null || !fromInclusive.isBefore(toExclusive)) {
            throw new InventoryException("A valid sales date range is required");
        }
        String sql = "SELECT COUNT(*), COALESCE(SUM(s.quantity),0), COALESCE(SUM(s.total),0) FROM sales s " +
            "WHERE s.sale_date>=? AND s.sale_date<? AND (s.order_id IS NULL OR EXISTS " +
            "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled'))";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(fromInclusive));
            ps.setDate(2, Date.valueOf(toExclusive));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new Summary(rs.getLong(1), rs.getLong(2), rs.getDouble(3));
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to summarize sales", e);
        }
    }

    public Summary allTimeSummary() {
        String sql = "SELECT COUNT(*), COALESCE(SUM(s.quantity),0), COALESCE(SUM(s.total),0) FROM sales s " +
            "WHERE s.order_id IS NULL OR EXISTS " +
            "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')";
        try (Connection c = Database.get(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return new Summary(rs.getLong(1), rs.getLong(2), rs.getDouble(3));
        } catch (SQLException e) {
            throw new InventoryException("Failed to summarize sales", e);
        }
    }

    public Map<Integer, Integer> unitsSoldByProductSince(LocalDate since) {
        String sql = "SELECT product_id, SUM(quantity) FROM sales WHERE sale_date>=? AND " +
            "(order_id IS NULL OR EXISTS (SELECT 1 FROM orders o WHERE o.id=sales.order_id AND o.status<>'Cancelled')) " +
            "GROUP BY product_id";
        Map<Integer, Integer> out = new LinkedHashMap<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(since));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.put(rs.getInt(1), rs.getInt(2));
            }
            return out;
        } catch (SQLException e) { throw new InventoryException("Failed to aggregate sales", e); }
    }

    public double totalRevenue() {
        return scalar("SELECT COALESCE(SUM(s.total),0) FROM sales s WHERE s.order_id IS NULL OR EXISTS " +
            "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')");
    }
    public double totalUnits() {
        return scalar("SELECT COALESCE(SUM(s.quantity),0) FROM sales s WHERE s.order_id IS NULL OR EXISTS " +
            "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled')");
    }

    private double scalar(String sql) {
        try (Connection c = Database.get(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next(); return rs.getDouble(1);
        } catch (SQLException e) { throw new InventoryException("Query failed", e); }
    }

    /** Aggregate SQL with GROUP BY: top sellers. */
    public List<Map<String, Object>> topSellers(int limit) {
        String sql = "SELECT p.name, SUM(s.quantity) AS units, SUM(s.total) AS revenue FROM sales s " +
                     "JOIN products p ON p.id = s.product_id WHERE s.order_id IS NULL OR EXISTS " +
                     "(SELECT 1 FROM orders o WHERE o.id=s.order_id AND o.status<>'Cancelled') " +
                     "GROUP BY p.name ORDER BY units DESC LIMIT ?";
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", rs.getString(1)); m.put("units", rs.getInt(2)); m.put("revenue", rs.getDouble(3));
                    out.add(m);
                }
            }
            return out;
        } catch (SQLException e) { throw new InventoryException("Failed to load top sellers", e); }
    }
}
