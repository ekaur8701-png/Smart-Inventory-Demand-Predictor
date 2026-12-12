package com.inventory.service;

import com.inventory.db.BusinessSettingsDao;
import com.inventory.exception.InventoryException;

import java.util.LinkedHashMap;
import java.util.Map;

public class BusinessSettingsService {
    private final BusinessSettingsDao dao = new BusinessSettingsDao();

    public Map<String, String> get() {
        return dao.findAll();
    }

    public Map<String, String> update(Map<String, String> values) {
        if (values == null) throw new InventoryException("Business settings are required");
        Map<String, String> clean = new LinkedHashMap<>();
        for (String key : BusinessSettingsDao.KEYS) {
            String value = values.get(key);
            if (value == null) value = "";
            value = value.trim();
            if (value.length() > 1000) throw new InventoryException("Business setting is too long: " + key);
            clean.put(key, value);
        }
        String email = clean.get("email");
        if (!email.isBlank() && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new InventoryException("Enter a valid business email address");
        }
        return dao.save(clean);
    }
}
