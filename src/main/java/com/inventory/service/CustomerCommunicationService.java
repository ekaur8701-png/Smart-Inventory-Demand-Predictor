package com.inventory.service;

import com.inventory.db.CustomerCommunicationDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.ContactMessage;
import com.inventory.model.CustomerFeedback;

import java.util.List;
import java.util.Map;

public class CustomerCommunicationService {
    private final CustomerCommunicationDao dao = new CustomerCommunicationDao();

    public CustomerFeedback feedback(String name, String email, String orderId, int rating, String category, String message) {
        if (blank(name) || blank(category) || blank(message)) throw new InventoryException("Name, category, rating, and feedback message are required");
        validateEmail(email);
        if (rating < 1 || rating > 5) throw new InventoryException("Rating must be between 1 and 5");
        return dao.addFeedback(name.trim(), email.trim(), clean(orderId), rating, category.trim(), message.trim());
    }

    public List<CustomerFeedback> feedback(boolean featured) { return dao.feedback(featured); }
    public List<Map<String, Object>> featuredFeedback() { return dao.featuredFeedback(); }

    public void deleteFeedback(int id) {
        if (id <= 0) throw new InventoryException("Invalid feedback ID");
        dao.deleteFeedback(id);
    }

    public ContactMessage contact(String name, String email, String subject, String message) {
        if (blank(name) || blank(subject) || blank(message)) throw new InventoryException("Name, subject, and message are required");
        validateEmail(email);
        return dao.addContact(name.trim(), email.trim(), subject.trim(), message.trim());
    }

    public List<ContactMessage> contacts() { return dao.contacts(); }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private String clean(String value) { return value == null ? "" : value.trim(); }
    private void validateEmail(String email) {
        if (email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new InventoryException("Enter a valid email address");
        }
    }
}
