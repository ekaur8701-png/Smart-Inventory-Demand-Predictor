package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.model.Supplier;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class SupplierDao {
    public List<Supplier> findAll(String query) {
        String sql = "SELECT * FROM suppliers WHERE LOWER(name) LIKE ? OR LOWER(COALESCE(email,'')) LIKE ? " +
            "OR LOWER(COALESCE(products_supplied,'')) LIKE ? ORDER BY name";
        String term = "%" + (query == null ? "" : query.trim().toLowerCase()) + "%";
        List<Supplier> suppliers = new ArrayList<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, term); ps.setString(2, term); ps.setString(3, term);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) suppliers.add(map(rs));
            }
            return suppliers;
        } catch (SQLException e) {
            throw new InventoryException("Failed to load suppliers", e);
        }
    }

    public Supplier insert(Supplier supplier) {
        String sql = "INSERT INTO suppliers(name,email,phone,address,products_supplied) VALUES(?,?,?,?,?)";
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, supplier);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new InventoryException("Could not retrieve supplier ID");
                return new Supplier(keys.getInt(1), supplier.name(), supplier.email(), supplier.phone(),
                    supplier.address(), supplier.productsSupplied());
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to add supplier", e);
        }
    }

    public Supplier update(Supplier supplier) {
        String sql = "UPDATE suppliers SET name=?,email=?,phone=?,address=?,products_supplied=? WHERE id=?";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, supplier);
            ps.setInt(6, supplier.id());
            if (ps.executeUpdate() == 0) throw new InventoryException("Supplier not found: " + supplier.id());
            return supplier;
        } catch (SQLException e) {
            throw new InventoryException("Failed to update supplier", e);
        }
    }

    public void delete(int id) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("DELETE FROM suppliers WHERE id=?")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) throw new InventoryException("Supplier not found: " + id);
        } catch (SQLException e) {
            throw new InventoryException("Failed to delete supplier", e);
        }
    }

    private Supplier map(ResultSet rs) throws SQLException {
        return new Supplier(rs.getInt("id"), rs.getString("name"), rs.getString("email"),
            rs.getString("phone"), rs.getString("address"), rs.getString("products_supplied"));
    }

    private void bind(PreparedStatement ps, Supplier supplier) throws SQLException {
        ps.setString(1, supplier.name()); ps.setString(2, supplier.email()); ps.setString(3, supplier.phone());
        ps.setString(4, supplier.address()); ps.setString(5, supplier.productsSupplied());
    }
}
