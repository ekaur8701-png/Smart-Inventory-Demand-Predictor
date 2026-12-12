package com.inventory.model;

public record Restock(long id, int productId, String productName, int supplierId, String supplierName,
                      int quantity, double unitCost, double totalCost, String restockDate, String status,
                      String createdAt, String receivedAt) {}
