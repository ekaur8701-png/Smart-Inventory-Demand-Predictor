package com.inventory.model;

public record OrderLine(int productId, String productName, int quantity, double unitPrice, double subtotal) {}
