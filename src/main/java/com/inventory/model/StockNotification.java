package com.inventory.model;

public record StockNotification(long id, int productId, String productName, int quantity,
                                int minimumStock, String status, boolean read, String updatedAt) {}
