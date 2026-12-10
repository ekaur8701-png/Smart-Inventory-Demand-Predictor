package com.inventory.model;

public record CustomerFeedback(int id, String customerName, String email, String orderId, int rating,
                               String category, String message, String createdAt) {}
