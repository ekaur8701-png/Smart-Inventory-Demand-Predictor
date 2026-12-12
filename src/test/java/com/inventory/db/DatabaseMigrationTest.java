package com.inventory.db;

import com.inventory.model.Product;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseMigrationTest {
    @BeforeAll
    static void initializeDatabase() {
        System.setProperty("inventory.db.url", "jdbc:h2:mem:auth_tests;DB_CLOSE_DELAY=-1");
        Database.init();
    }

    @Test
    void createsNotificationSchemaWithoutDeletingExistingProductAndSalesRows() throws Exception {
        Product product = new Product(0, "Migration Check", "Test", "GENERAL", 12.5, 9, 4);
        int productId = new ProductDao().insert(product);
        new SaleDao().insert(productId, 2, 25.0, LocalDate.now());

        Database.init();

        try (Connection c = Database.get()) {
            try (PreparedStatement ps = c.prepareStatement("SELECT quantity,reorder_level FROM products WHERE id=?")) {
                ps.setInt(1, productId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(9, rs.getInt("quantity"));
                    assertEquals(4, rs.getInt("reorder_level"));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT quantity FROM sales WHERE product_id=?")) {
                ps.setInt(1, productId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(2, rs.getInt("quantity"));
                }
            }
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES " +
                     "WHERE TABLE_NAME IN ('STOCK_NOTIFICATIONS','RESTOCKS','BUSINESS_SETTINGS')")) {
                assertTrue(rs.next());
                assertEquals(3, rs.getInt(1));
            }
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS " +
                     "WHERE TABLE_NAME='PRODUCTS' AND COLUMN_NAME='PURCHASE_PRICE'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }
}
