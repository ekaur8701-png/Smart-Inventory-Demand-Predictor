package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.model.Product;
import com.inventory.model.ProductFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class SeedData {
    private static final int MINIMUM_CATALOG_SIZE = 25;

    private static final List<Product> DEMO_PRODUCTS = List.of(
        product("Spiral Notebook", "Stationery", "GENERAL", 180, 75, 32, 8),
        product("A4 Copier Paper Ream", "Stationery", "GENERAL", 520, 380, 20, 5),
        product("Blue Ballpoint Pen Pack", "Stationery", "GENERAL", 120, 45, 45, 10),
        product("Pastel Highlighter Set", "Stationery", "GENERAL", 240, 95, 16, 5),
        product("Sticky Notes - Assorted", "Stationery", "GENERAL", 90, 35, 28, 8),
        product("Graph Ruled Notebook", "Stationery", "GENERAL", 160, 65, 24, 6),
        product("Fine Tip Marker Set", "Stationery", "GENERAL", 210, 80, 14, 5),
        product("Desktop Stapler", "Office Supplies", "GENERAL", 260, 110, 12, 4),
        product("Java Programming Handbook", "Books", "GENERAL", 899, 520, 10, 3),
        product("Business Analytics Textbook", "Books", "GENERAL", 760, 440, 8, 2),
        product("Data Structures Guide", "Books", "GENERAL", 650, 380, 7, 2),
        product("Web Design Essentials", "Books", "GENERAL", 720, 400, 9, 3),
        product("Wireless Optical Mouse", "Electronics", "ELECTRONIC", 799, 420, 20, 5),
        product("Mechanical Keyboard", "Electronics", "ELECTRONIC", 2199, 1300, 12, 3),
        product("USB-C Charging Cable", "Electronics", "ELECTRONIC", 299, 100, 40, 10),
        product("32GB USB Flash Drive", "Electronics", "ELECTRONIC", 499, 250, 22, 6),
        product("Noise-Cancelling Headphones", "Electronics", "ELECTRONIC", 3499, 2400, 9, 3),
        product("Scientific Calculator", "Electronics", "ELECTRONIC", 1299, 760, 10, 3),
        product("20W USB-C Wall Charger", "Electronics", "ELECTRONIC", 899, 540, 16, 4),
        product("HD USB Webcam", "Electronics", "ELECTRONIC", 2499, 1550, 8, 2),
        product("Aluminum Laptop Stand", "Electronics", "ELECTRONIC", 1599, 950, 11, 3),
        product("Portable Bluetooth Speaker", "Electronics", "ELECTRONIC", 1999, 1200, 10, 3),
        product("LED Desk Lamp", "Home & Office", "GENERAL", 1199, 650, 13, 4),
        product("Stainless Steel Water Bottle", "Home & Office", "GENERAL", 549, 250, 18, 5),
        product("Ceramic Coffee Mug", "Home & Office", "GENERAL", 299, 110, 20, 5),
        product("Everyday Backpack", "Bags", "GENERAL", 1499, 900, 9, 3)
    );

    private SeedData() {}

    public static void loadIfEmpty() {
        loadIfBelowMinimum(new ProductDao());
    }

    static void loadIfBelowMinimum(ProductDao productDao) {
        List<Product> existing = productDao.findAll();
        if (existing.size() >= MINIMUM_CATALOG_SIZE) return;

        Set<String> existingNames = new HashSet<>();
        existing.forEach(product -> existingNames.add(product.getName().toLowerCase(Locale.ROOT)));
        for (Product product : DEMO_PRODUCTS) {
            if (existing.size() >= MINIMUM_CATALOG_SIZE) break;
            if (existingNames.add(product.getName().toLowerCase(Locale.ROOT))) {
                productDao.insert(product);
                existing.add(product);
            }
        }
    }

    private static Product product(String name, String category, String type, double price,
                                   double purchasePrice, int quantity, int reorderLevel) {
        return ProductFactory.create(0, type, name, category, price, purchasePrice, quantity, reorderLevel);
    }
}
