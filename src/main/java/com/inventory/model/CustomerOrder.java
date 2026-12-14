package com.inventory.model;

import java.util.List;

public record CustomerOrder(String orderNumber, String customerName, String customerEmail, String status,
                            double total, String createdAt, List<OrderLine> items, String invoiceNumber,
                            String shippingAddress, String shippingPhone, String shippingMethod,
                            String paymentMethod) {}
