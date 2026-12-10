package com.inventory.model;

public record ContactMessage(int id, String name, String email, String subject, String message, String createdAt) {}
