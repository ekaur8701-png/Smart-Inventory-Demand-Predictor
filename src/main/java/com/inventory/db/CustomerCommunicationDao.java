package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.model.ContactMessage;
import com.inventory.model.CustomerFeedback;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public class CustomerCommunicationDao {
    public CustomerFeedback addFeedback(String name, String email, String orderId, int rating, String category, String message) {
        String sql = "INSERT INTO customer_feedback(customer_name,email,order_id,rating,category,message,created_at) VALUES(?,?,?,?,?,?,?)";
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name); ps.setString(2, email); ps.setString(3, orderId); ps.setInt(4, rating);
            ps.setString(5, category); ps.setString(6, message); ps.setTimestamp(7, Timestamp.valueOf(LocalDateTime.now()));
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new InventoryException("Could not save feedback");
                return new CustomerFeedback(keys.getInt(1), name, email, orderId, rating, category, message,
                    LocalDateTime.now().toString());
            }
        } catch (SQLException e) { throw new InventoryException("Failed to save customer feedback", e); }
    }

    public List<CustomerFeedback> feedback(boolean featuredOnly) {
        String sql = "SELECT * FROM customer_feedback " + (featuredOnly ? "WHERE rating>=4 " : "") +
            "ORDER BY created_at DESC" + (featuredOnly ? " LIMIT 6" : "");
        List<CustomerFeedback> rows = new ArrayList<>();
        try (Connection c = Database.get(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            while (rs.next()) rows.add(new CustomerFeedback(rs.getInt("id"), rs.getString("customer_name"),
                rs.getString("email"), rs.getString("order_id"), rs.getInt("rating"), rs.getString("category"),
                rs.getString("message"), rs.getTimestamp("created_at").toString()));
            return rows;
        } catch (SQLException e) { throw new InventoryException("Failed to load customer feedback", e); }
    }

    public List<Map<String, Object>> featuredFeedback() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (CustomerFeedback feedback : feedback(true)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("customerName", feedback.customerName());
            item.put("rating", feedback.rating());
            item.put("category", feedback.category());
            item.put("message", feedback.message());
            item.put("createdAt", feedback.createdAt());
            items.add(item);
        }
        return items;
    }

    public void deleteFeedback(int id) {
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement("DELETE FROM customer_feedback WHERE id=?")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) throw new InventoryException("Feedback not found: " + id);
        } catch (SQLException e) { throw new InventoryException("Failed to delete feedback", e); }
    }

    public ContactMessage addContact(String name, String email, String subject, String message) {
        String sql = "INSERT INTO contact_messages(name,email,subject,message,created_at) VALUES(?,?,?,?,?)";
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name); ps.setString(2, email); ps.setString(3, subject); ps.setString(4, message);
            ps.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now())); ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw new InventoryException("Could not save contact message");
                return new ContactMessage(keys.getInt(1), name, email, subject, message, LocalDateTime.now().toString());
            }
        } catch (SQLException e) { throw new InventoryException("Failed to save contact message", e); }
    }

    public List<ContactMessage> contacts() {
        List<ContactMessage> rows = new ArrayList<>();
        try (Connection c = Database.get(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT * FROM contact_messages ORDER BY created_at DESC")) {
            while (rs.next()) rows.add(new ContactMessage(rs.getInt("id"), rs.getString("name"),
                rs.getString("email"), rs.getString("subject"), rs.getString("message"),
                rs.getTimestamp("created_at").toString()));
            return rows;
        } catch (SQLException e) { throw new InventoryException("Failed to load contact messages", e); }
    }
}
