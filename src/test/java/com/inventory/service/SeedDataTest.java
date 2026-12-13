package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.model.Product;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeedDataTest {
    @Test
    void fillsAnEmptyCatalogWithAtLeastTwentyFiveDistinctProductsOnlyOnce() {
        MemoryProductDao products = new MemoryProductDao();

        SeedData.loadIfBelowMinimum(products);

        assertTrue(products.rows.size() >= 25);
        Set<String> names = new HashSet<>();
        for (Product product : products.rows) {
            assertTrue(names.add(product.getName().toLowerCase()));
            assertTrue(product.getPrice() > 0);
            assertTrue(product.getQuantity() > 0);
        }

        SeedData.loadIfBelowMinimum(products);
        assertEquals(names.size(), products.rows.size());
    }

    @Test
    void addsDemoProductsWithoutReplacingExistingInventory() {
        MemoryProductDao products = new MemoryProductDao();
        Product existing = new Product(1, "My Existing Product", "Custom", "GENERAL",
            42, 17, 6, 2);
        products.rows.add(existing);

        SeedData.loadIfBelowMinimum(products);

        assertTrue(products.rows.size() >= 25);
        assertTrue(products.rows.contains(existing));
        assertEquals(1, products.rows.stream()
            .filter(product -> product.getName().equals("My Existing Product")).count());
    }

    private static final class MemoryProductDao extends ProductDao {
        private final List<Product> rows = new ArrayList<>();

        @Override
        public List<Product> findAll() {
            return new ArrayList<>(rows);
        }

        @Override
        public int insert(Product product) {
            rows.add(product);
            return rows.size();
        }
    }
}
