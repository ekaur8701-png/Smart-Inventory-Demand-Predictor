package com.inventory.service;

import com.inventory.db.Database;
import com.inventory.db.OrderDao;
import com.inventory.db.ProductDao;
import com.inventory.db.RestockDao;
import com.inventory.db.SaleDao;
import com.inventory.db.SupplierDao;
import com.inventory.exception.InventoryException;
import com.inventory.exception.OutOfStockException;
import com.inventory.model.Product;
import com.inventory.model.Supplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryTransactionTest {
    @BeforeAll
    static void initializeDatabase() {
        System.setProperty("inventory.db.url", "jdbc:h2:mem:inventory_transaction_tests;DB_CLOSE_DELAY=-1");
        Database.init();
    }

    @Test
    void saleDeductionAndSaleRecordCommitTogetherAndRejectOverselling() throws Exception {
        ProductDao products = new ProductDao();
        int productId = products.insert(new Product(0, "Transaction sale", "Test", "GENERAL",
            12.5, 5.0, 4, 2));
        SaleDao sales = new SaleDao();

        assertThrows(OutOfStockException.class, () -> sales.recordSale(productId, 5, LocalDate.now()));
        assertEquals(4, products.findById(productId).getQuantity());
        assertEquals(0, salesFor(productId));

        var sale = sales.recordSale(productId, 3, LocalDate.now());
        assertEquals(37.5, sale.getTotal(), 0.001);
        assertEquals(1, salesFor(productId));
        assertEquals(1, products.findById(productId).getQuantity());
    }

    @Test
    void pendingRestockDoesNotChangeStockAndReceiptCanOnlyBeAppliedOnce() {
        ProductDao products = new ProductDao();
        int productId = products.insert(new Product(0, "Transaction restock", "Test", "GENERAL",
            20, 0, 2, 1));
        SupplierDao suppliers = new SupplierDao();
        Supplier supplier = suppliers.insert(new Supplier(0, "Transaction supplier", "", "", "", ""));
        supplier = suppliers.update(new Supplier(supplier.id(), "Updated transaction supplier",
            "supplier@example.test", "555-0100", "Shop address", "Test stock"));
        assertEquals("Updated transaction supplier", suppliers.findAll("updated").get(0).name());
        RestockDao restocks = new RestockDao();

        var pending = restocks.create(productId, supplier.id(), 6, 8.25, LocalDate.now());
        assertEquals("PENDING", pending.status());
        assertEquals(2, products.findById(productId).getQuantity());

        var received = restocks.receive(pending.id());
        assertEquals("RECEIVED", received.status());
        assertEquals(8, products.findById(productId).getQuantity());
        assertEquals(8.25, products.findById(productId).getPurchasePrice(), 0.001);
        assertEquals(49.5, received.totalCost(), 0.001);
        assertTrue(restocks.findAll("RECEIVED", supplier.id()).stream()
            .anyMatch(record -> record.id() == received.id()));
        assertThrows(InventoryException.class, () -> restocks.receive(pending.id()));
        assertEquals(8, products.findById(productId).getQuantity());
    }

    @Test
    void deletingProductsNeverDeletesHistoricalTransactions() throws Exception {
        ProductDao products = new ProductDao();
        int productId = products.insert(new Product(0, "Protected history", "Test", "GENERAL",
            5, 0, 3, 1));
        new SaleDao().recordSale(productId, 1, LocalDate.now());

        assertThrows(InventoryException.class, () -> products.delete(productId));
        assertEquals(1, salesFor(productId));
        assertEquals(2, products.findById(productId).getQuantity());
    }

    @Test
    void orderStoresShippingAndPaymentSelectionsWithTheOrder() {
        ProductDao products = new ProductDao();
        int productId = products.insert(new Product(0, "Checkout test item", "Test", "GENERAL",
            15, 0, 3, 1));
        OrderDao orders = new OrderDao();

        var created = orders.create("Checkout Customer", "checkout@example.test",
            Map.of(productId, 1), "12 Main Street, Pune, Maharashtra, 411001",
            "9876543210", "EXPRESS", "ONLINE_DEMO");
        var loaded = orders.findByNumber(created.orderNumber());

        assertEquals("12 Main Street, Pune, Maharashtra, 411001", loaded.shippingAddress());
        assertEquals("9876543210", loaded.shippingPhone());
        assertEquals("EXPRESS", loaded.shippingMethod());
        assertEquals("ONLINE_DEMO", loaded.paymentMethod());

        assertThrows(InventoryException.class, () -> new OrderService().place("Checkout Customer",
            "checkout@example.test", Map.of(productId, 1), "12 Main Street", "Pune", "Maharashtra",
            "411001", "9876543210", "OVERNIGHT", "CASH_ON_DELIVERY"));
    }

    @Test
    void dashboardSummariesAreBasedOnPersistedInventoryAndSales() {
        int productId = new ProductDao().insert(new Product(0, "Dashboard actual record", "Test",
            "GENERAL", 7, 3, 4, 2));
        var sale = new SaleDao().recordSale(productId, 1, LocalDate.now());

        Map<String, Object> report = new InventoryService().report();
        SaleDao.Summary today = (SaleDao.Summary) report.get("todaySales");
        List<?> recentSales = (List<?>) report.get("recentSales");

        assertTrue(((Number) report.get("totalProducts")).intValue() > 0);
        assertTrue(((Number) report.get("totalStock")).intValue() > 0);
        assertTrue(((Number) report.get("stockValue")).doubleValue() >= 9);
        assertTrue(today.entries() > 0);
        assertTrue(today.revenue() >= sale.getTotal());
        assertTrue(recentSales.stream().anyMatch(row -> ((com.inventory.model.Sale) row).getId() == sale.getId()));
    }

    private long salesFor(int productId) throws Exception {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM sales WHERE product_id=?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
