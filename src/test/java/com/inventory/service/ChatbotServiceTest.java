package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.SaleDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.ChatbotResponse;
import com.inventory.model.Product;
import com.inventory.model.Sale;
import com.inventory.model.Suggestion;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatbotServiceTest {
    private static final List<Product> PRODUCTS = List.of(
        new Product(1, "Blue Pen", "Stationery", "GENERAL", 10, 8, 15),
        new Product(2, "Wireless Mouse", "Electronics", "ELECTRONIC", 450, 30, 6),
        new Product(3, "USB Cable", "Electronics", "ELECTRONIC", 150, 0, 10)
    );

    private static final List<Suggestion> SUGGESTIONS = List.of(
        new Suggestion(1, "Blue Pen", 8, 15, 0.2, 30, 22, "LOW"),
        new Suggestion(2, "Wireless Mouse", 30, 6, 1.0, 30, 0, "OK"),
        new Suggestion(3, "USB Cable", 0, 10, 0.5, 0, 20, "OUT")
    );

    private final StubSaleDao saleDao = new StubSaleDao();
    private final ChatbotService service = new ChatbotService(
        new StubProductDao(), saleDao, new StubInventoryService());

    @Test
    void recognizesLowStockAndRestockSynonymsFromLiveSuggestions() {
        ChatbotResponse low = service.respond("Which products are running out?", "STAFF");
        ChatbotResponse restock = service.respond("What items need restocking?", "ADMIN");

        assertTrue(low.reply().contains("Blue Pen"));
        assertTrue(low.reply().contains("8 in stock"));
        assertTrue(restock.reply().contains("Blue Pen"));
        assertTrue(restock.reply().contains("22 units"));
    }

    @Test
    void recognizesOutOfStockAndShowsProductName() {
        ChatbotResponse response = service.respond("Show items with no stock", "ADMIN");

        assertTrue(response.reply().contains("USB Cable"));
        assertTrue(response.reply().contains("0 in stock"));
    }

    @Test
    void matchesMinorProductNameTyposForPriceQuestions() {
        ChatbotResponse response = service.respond("What is the price of wireless mous?", "STAFF");

        assertTrue(response.reply().contains("Wireless Mouse"));
        assertTrue(response.reply().contains("₹450.00"));
    }

    @Test
    void answersCatalogAndSalesHistoryQuestionsFromExistingDaos() {
        ChatbotResponse count = service.respond("How many products are available?", "CUSTOMER");
        ChatbotResponse products = service.respond("Show all products", "STAFF");
        ChatbotResponse total = service.respond("Show total sales", "ADMIN");
        ChatbotResponse recent = service.respond("Show recent sales", "STAFF");

        assertTrue(count.reply().contains("3 products in the catalog; 2 currently have stock"));
        assertTrue(products.reply().contains("Blue Pen"));
        assertTrue(products.reply().contains("Wireless Mouse"));
        assertTrue(total.reply().contains("9 sale entries, 20 units sold"));
        assertTrue(recent.reply().contains(LocalDate.now() + " — Wireless Mouse"));
    }

    @Test
    void explainsHowToRestockWithoutChangingInventory() {
        ChatbotResponse staffResponse = service.respond("How do I restock?", "STAFF");
        ChatbotResponse adminResponse = service.respond("How do I restock?", "ADMIN");

        assertTrue(staffResponse.reply().contains("administrator-only"));
        assertTrue(adminResponse.reply().contains("supplier-linked pending record"));
        assertTrue(adminResponse.reply().contains("confirm receipt"));
    }

    @Test
    void answersDateBoundSalesQuestionsWithRealAggregateMethods() {
        ChatbotResponse today = service.respond("What are today's sales?", "STAFF");
        ChatbotResponse monthly = service.respond("What is the monthly revenue?", "ADMIN");

        assertTrue(today.reply().contains("2 sale entries, 5 units"));
        assertTrue(monthly.reply().contains("₹1,234.50"));
        assertEquals(LocalDate.now(), saleDao.fromDates.get(0));
        assertEquals(LocalDate.now().withDayOfMonth(1), saleDao.fromDates.get(1));
    }

    @Test
    void doesNotExposeSalesInsightsToCustomers() {
        for (String question : List.of("Show total sales", "How many units have been sold?",
                "Which product sells most?")) {
            ChatbotResponse response = service.respond(question, "CUSTOMER");
            assertTrue(response.reply().contains("available to staff accounts"));
        }
        assertEquals(0, saleDao.allTimeSummaryCalls);
        assertEquals(0, saleDao.topSellerCalls);
    }

    @Test
    void validatesMessagesAndProvidesAFallbackForUnknownQuestions() {
        assertThrows(InventoryException.class, () -> service.respond("  ", "STAFF"));
        assertThrows(InventoryException.class,
            () -> service.respond("x".repeat(ChatbotService.MAX_MESSAGE_LENGTH + 1), "STAFF"));
        assertTrue(service.respond("Can you tell me a joke?", "STAFF").reply().contains("I can help"));
    }

    private static final class StubProductDao extends ProductDao {
        @Override public List<Product> findAll() { return PRODUCTS; }
    }

    private static final class StubSaleDao extends SaleDao {
        private final java.util.ArrayList<LocalDate> fromDates = new java.util.ArrayList<>();
        private int allTimeSummaryCalls;
        private int topSellerCalls;

        @Override
        public Summary summary(LocalDate fromInclusive, LocalDate toExclusive) {
            fromDates.add(fromInclusive);
            if (toExclusive.equals(fromInclusive.plusDays(1))) return new Summary(2, 5, 500);
            return new Summary(4, 12, 1234.5);
        }

        @Override
        public Summary allTimeSummary() {
            allTimeSummaryCalls++;
            return new Summary(9, 20, 2000);
        }

        @Override
        public List<Map<String, Object>> topSellers(int limit) {
            topSellerCalls++;
            return List.of(Map.of("name", "Wireless Mouse", "units", 10, "revenue", 4500.0));
        }

        @Override
        public List<Sale> recent(int limit) {
            return List.of(new Sale(1, 2, "Wireless Mouse", 1, 450, LocalDate.now().toString()));
        }
    }

    private static final class StubInventoryService extends InventoryService {
        @Override public List<Suggestion> suggestions() { return SUGGESTIONS; }
    }
}
