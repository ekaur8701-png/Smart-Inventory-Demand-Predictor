package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.SaleDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.ChatbotResponse;
import com.inventory.model.Product;
import com.inventory.model.Sale;
import com.inventory.model.Suggestion;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Rule-based assistant backed by the existing inventory and sales data. */
public class ChatbotService {
    public static final int MAX_MESSAGE_LENGTH = 500;

    private static final String FALLBACK = "I can help with live shop inventory, sales, restocking, and business totals. " +
        "Try asking about a product or choose a suggested question.";
    private static final Set<String> PRODUCT_QUERY_STOP_WORDS = Set.of(
        "a", "about", "all", "an", "and", "are", "available", "can", "cost", "do", "find", "for",
        "have", "how", "in", "is", "item", "items", "latest", "list", "look", "many", "me", "much",
        "my", "of", "on", "out", "please", "price", "product", "products", "quantity", "qty",
        "recent", "search", "show", "sold", "stock", "the", "to", "unit", "units", "up", "what",
        "which", "with", "you"
    );

    private final ProductDao productDao;
    private final SaleDao saleDao;
    private final InventoryService inventory;

    public ChatbotService() {
        this(new ProductDao(), new SaleDao(), new InventoryService());
    }

    ChatbotService(ProductDao productDao, SaleDao saleDao, InventoryService inventory) {
        this.productDao = productDao;
        this.saleDao = saleDao;
        this.inventory = inventory;
    }

    public ChatbotResponse respond(String message, String role) {
        if (message == null || message.isBlank()) {
            throw new InventoryException("Please enter a message.");
        }
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new InventoryException("Keep your message to 500 characters or fewer.");
        }

        String question = normalize(message);
        boolean staff = "STAFF".equals(role) || "ADMIN".equals(role);
        if ("STAFF".equals(role) && isAdminOnlyQuestion(question)) {
            return new ChatbotResponse("Restock planning, demand forecasts, and business-wide revenue summaries are administrator-only.");
        }
        String help = helpAnswer(question, staff);
        if (help != null) return new ChatbotResponse(help);

        if (isStaffDataQuestion(question) && !staff) {
            return new ChatbotResponse("That inventory or sales insight is available to staff accounts. " +
                "As a customer, I can help you browse products, check a product's price or availability, and use the store.");
        }

        if (containsAny(question, "out of stock", "out of stocks", "no stock", "zero stock", "stock is zero")) {
            return new ChatbotResponse(stockStatus("OUT"));
        }
        if (containsAny(question, "low stock", "low in stock", "low inventory", "running low", "running out",
                "below reorder", "below the reorder level")) {
            return new ChatbotResponse(stockStatus("LOW"));
        }
        if (isRestockQuestion(question)) {
            return new ChatbotResponse(restockAdvice());
        }
        if (containsAny(question, "high demand", "highest demand", "most in demand", "fast moving",
                "fast moving products")) {
            return new ChatbotResponse(demandAdvice(true));
        }
        if (containsAny(question, "low demand", "lowest demand", "slow moving", "least in demand")) {
            return new ChatbotResponse(demandAdvice(false));
        }
        if (isMonthlyRevenueQuestion(question)) {
            LocalDate start = LocalDate.now().withDayOfMonth(1);
            SaleDao.Summary summary = saleDao.summary(start, start.plusMonths(1));
            return new ChatbotResponse("Revenue this month (" + start.format(DateTimeFormatter.ofPattern("MMMM yyyy")) +
                "): " + money(summary.revenue()) + " from " + summary.entries() + " sale entries.");
        }
        if (isTodaySalesQuestion(question)) {
            LocalDate today = LocalDate.now();
            SaleDao.Summary summary = saleDao.summary(today, today.plusDays(1));
            return new ChatbotResponse("Today's sales (" + today + "): " + summary.entries() +
                " sale entries, " + summary.units() + " units, and " + money(summary.revenue()) + " revenue.");
        }
        if (isTopSellerQuestion(question)) {
            return new ChatbotResponse(topSellers());
        }
        if (containsAny(question, "recent sales", "latest sales", "last sales", "show sales", "sales history")) {
            return new ChatbotResponse(recentSales());
        }
        if (containsAny(question, "total sales", "overall sales", "all time sales", "all-time sales",
                "total revenue", "total units sold", "how many units sold", "units sold",
                "units have been sold", "sold units")) {
            SaleDao.Summary summary = saleDao.allTimeSummary();
            return new ChatbotResponse("All-time sales: " + summary.entries() + " sale entries, " +
                summary.units() + " units sold, and " + money(summary.revenue()) + " revenue.");
        }
        if (containsAny(question, "inventory value", "value of inventory", "stock value", "worth of my stock")) {
            double value = productDao.findAll().stream().mapToDouble(Product::stockValue).sum();
            return new ChatbotResponse("Current inventory value at listed unit prices: " + money(value) + ".");
        }
        if (containsAny(question, "show all products", "list all products", "all products", "show products",
                "list products", "what products do you have", "products in catalog", "product catalogue",
                "product catalog")) {
            return new ChatbotResponse(listProducts(productDao.findAll()));
        }
        if (containsAny(question, "how many products", "number of products", "product count",
                "products available", "available products")) {
            List<Product> products = productDao.findAll();
            long available = products.stream().filter(product -> product.getQuantity() > 0).count();
            return new ChatbotResponse("There are " + products.size() + " products in the catalog; " +
                available + " currently have stock available.");
        }

        boolean priceQuestion = containsAny(question, "price", "cost", "how much is", "how much does");
        boolean stockQuestion = containsAny(question, "stock of", "quantity of", "how many in stock",
            "how much stock", "availability of", "available quantity");
        boolean searchQuestion = containsAny(question, "search for", "find product", "look for",
            "do you have", "tell me about", "product named", "show me");
        if (priceQuestion || stockQuestion || searchQuestion) {
            List<Product> matches = findProducts(question, productDao.findAll());
            if (matches.isEmpty()) {
                return new ChatbotResponse("I couldn't match that to a product. Try its full name, a partial name, " +
                    "or ask me to show all products.");
            }
            return new ChatbotResponse(productDetails(matches));
        }

        List<Product> possibleProductMatches = findProducts(question, productDao.findAll());
        if (!possibleProductMatches.isEmpty()) return new ChatbotResponse(productDetails(possibleProductMatches));
        return new ChatbotResponse(FALLBACK);
    }

    private String helpAnswer(String question, boolean staff) {
        boolean howTo = containsAny(question, "how to", "how do i", "how can i", "steps to", "guide me",
            "where can i", "where do i");
        if (containsAny(question, "add product", "add a product", "add products", "new product", "create a product",
                "edit product", "edit a product", "edit products", "update product", "update products",
                "delete product", "delete a product", "delete products")) {
            if (!staff) return "Product management is available to staff accounts. Customers can browse products in Shop.";
            if (containsAny(question, "edit product", "edit a product", "update product")) {
                return "To edit a product, open Inventory and update its catalog details. Use sales or received restocks to change stock.";
            }
            if (containsAny(question, "delete product", "delete a product")) {
                return "To delete a product, open Inventory and choose Delete on its row. Products in active customer orders cannot be deleted.";
            }
            return "To add a product, open Inventory, enter its name, category, type, price, opening stock, and reorder level, then choose Add product.";
        }
        if (containsAny(question, "record a sale", "record sale", "enter a sale", "how to sell", "how do i sell")) {
            if (!staff) return "Recording sales is available to staff accounts. You can place a customer order from Shop.";
            return "Open Record a Sale, choose an in-stock product and quantity, review the total, then select Record sale. Stock and sales history update together.";
        }
        if (containsAny(question, "place an order", "place order", "checkout", "order a product") && howTo) {
            return "Customer checkout is disabled. For an in-person purchase, use Record a Sale to save the transaction and deduct stock.";
        }
        if (containsAny(question, "restock", "restocking", "restocked", "replenish", "reorder", "receive stock") && howTo) {
            if (!staff) return "Restock planning is available to staff accounts.";
            return "Open Restock, create a supplier-linked pending record, and confirm receipt only after the goods arrive.";
        }
        if (containsAny(question, "sales history", "check sales", "view sales") && howTo) {
            if (!staff) return "Sales History is available to staff accounts. Your personal purchases are under My Orders.";
            return "Open Sales History to review recent sales. You can search by product, filter by dates, and export the complete sales report as CSV.";
        }
        if (containsAny(question, "dashboard") && howTo) {
            if (!staff) return "The Dashboard is available to staff accounts. Customers can browse Shop and track orders in My Orders.";
            return "Open Dashboard to see stock health, inventory value, sales totals, restock status, and recent activity permitted for your role.";
        }
        return null;
    }

    private boolean isStaffDataQuestion(String question) {
        return containsAny(question, "out of stock", "out of stocks", "no stock", "zero stock", "stock is zero",
            "low stock", "low in stock", "low inventory", "running low", "running out", "below reorder", "below the reorder level",
            "high demand", "highest demand", "most in demand", "fast moving", "low demand", "lowest demand",
            "slow moving", "least in demand", "restock", "restocking", "reorder", "replenishment", "sales", "revenue",
            "units sold", "units have been sold", "sold units", "top seller", "top selling", "best selling",
            "best seller", "sells the most", "sell the most", "sells most", "sell most", "highest selling",
            "most sold", "most popular product", "how many units should i order", "suggested order", "inventory value",
            "value of inventory", "stock value", "worth of my stock");
    }

    private boolean isAdminOnlyQuestion(String question) {
        return containsAny(question, "restock", "restocking", "reorder", "replenishment", "forecast",
            "demand", "monthly revenue", "revenue this month", "this month revenue", "monthly sales",
            "all time sales", "all-time sales", "total sales", "overall sales", "total revenue",
            "overall revenue", "top seller", "top selling",
            "best selling", "best seller", "inventory value", "value of inventory", "stock value");
    }

    private boolean isRestockQuestion(String question) {
        return containsAny(question, "need to restock", "need restock", "should i restock", "products to restock",
            "which products should i restock", "which products need restocking", "items need restocking",
            "need restocking", "restock suggestions",
            "reorder", "replenishment", "how many units should i order", "suggested order");
    }

    private boolean isMonthlyRevenueQuestion(String question) {
        return containsAny(question, "monthly revenue", "revenue this month", "this month revenue",
            "revenue for this month", "month to date revenue", "monthly sales");
    }

    private boolean isTodaySalesQuestion(String question) {
        boolean today = containsAny(question, "today", "todays", "today s");
        return today && containsAny(question, "sale", "sales", "revenue", "units sold");
    }

    private boolean isTopSellerQuestion(String question) {
        return containsAny(question, "top seller", "top selling", "best selling", "best seller",
            "sells the most", "sell the most", "sells most", "sell most", "highest selling",
            "most sold", "most popular product");
    }

    private String stockStatus(String status) {
        List<Suggestion> matches = inventory.suggestions().stream()
            .filter(suggestion -> status.equals(suggestion.status()))
            .toList();
        if (matches.isEmpty()) return status.equals("OUT")
            ? "There are no out-of-stock products right now."
            : "There are no products currently marked low in stock.";
        String heading = status.equals("OUT") ? "Out-of-stock products:" : "Low-stock products:";
        return heading + "\n" + matches.stream()
            .map(suggestion -> "• " + suggestion.name() + " — " + suggestion.quantity() + " in stock (reorder level " +
                suggestion.reorderLevel() + ")")
            .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String restockAdvice() {
        List<Suggestion> matches = inventory.suggestions().stream()
            .filter(suggestion -> !"OK".equals(suggestion.status()))
            .toList();
        if (matches.isEmpty()) return "No products currently need restocking based on stock levels and recent demand.";
        return "Products to review for restocking:\n" + matches.stream()
            .map(suggestion -> "• " + suggestion.name() + " — " + suggestion.status() + ", " +
                suggestion.quantity() + " in stock; suggested order: " + suggestion.suggestedOrder() + " units")
            .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String demandAdvice(boolean high) {
        List<Suggestion> sorted = new ArrayList<>(inventory.suggestions());
        Comparator<Suggestion> byDemand = Comparator.comparingDouble(Suggestion::avgDailySales);
        sorted.sort(high ? byDemand.reversed() : byDemand);
        if (high) sorted.removeIf(suggestion -> suggestion.avgDailySales() <= 0);
        if (sorted.isEmpty()) {
            return high ? "There are no recorded sales in the demand-estimation window yet."
                : "There are no products in the catalog to compare demand.";
        }
        String label = high ? "Highest" : "Lowest";
        return label + " demand over the recent 30-day window (average units per day):\n" +
            sorted.stream().limit(5)
                .map(suggestion -> "• " + suggestion.name() + " — " + suggestion.avgDailySales() + " units/day")
                .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String topSellers() {
        List<Map<String, Object>> sellers = saleDao.topSellers(5);
        if (sellers.isEmpty()) return "There are no recorded sales to rank yet.";
        return "Top-selling products (all recorded sales):\n" + sellers.stream()
            .map(seller -> "• " + seller.get("name") + " — " + seller.get("units") + " units, " +
                money(((Number) seller.get("revenue")).doubleValue()) + " revenue")
            .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String recentSales() {
        List<Sale> recent = saleDao.recent(5);
        if (recent.isEmpty()) return "There are no recorded sales yet.";
        return "Most recent sale entries:\n" + recent.stream()
            .map(sale -> "• " + sale.getDate() + " — " + sale.getProductName() + " × " +
                sale.getQuantity() + " · " + money(sale.getTotal()))
            .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String listProducts(List<Product> products) {
        if (products.isEmpty()) return "The product catalog is empty.";
        return "Products in the catalog (" + products.size() + "):\n" + products.stream()
            .map(this::productLine)
            .reduce((first, next) -> first + "\n" + next).orElse("");
    }

    private String productDetails(List<Product> products) {
        return products.stream().map(this::productLine)
            .reduce((first, next) -> first + "\n" + next).orElse(FALLBACK);
    }

    private String productLine(Product product) {
        String availability = product.getQuantity() == 0 ? "out of stock"
            : product.getQuantity() <= product.getReorderLevel() ? "low stock" : "available";
        return "• " + product.getName() + " — " + product.getQuantity() + " in stock, " +
            money(product.getPrice()) + " each (" + availability + ")";
    }

    private List<Product> findProducts(String question, List<Product> products) {
        String normalizedQuestion = " " + question + " ";
        List<Product> directMatches = products.stream()
            .filter(product -> {
                String name = normalize(product.getName());
                return !name.isEmpty() && normalizedQuestion.contains(" " + name + " ");
            })
            .toList();
        if (!directMatches.isEmpty()) return directMatches;

        List<String> queryTokens = List.of(question.split(" ")).stream()
            .filter(token -> token.length() > 1 && !PRODUCT_QUERY_STOP_WORDS.contains(token))
            .toList();
        if (queryTokens.isEmpty()) return List.of();

        int bestMatches = 0;
        List<Product> matches = new ArrayList<>();
        for (Product product : products) {
            List<String> nameTokens = List.of(normalize(product.getName()).split(" "));
            int matchedTokens = 0;
            for (String queryToken : queryTokens) {
                if (nameTokens.stream().anyMatch(nameToken -> tokenMatches(queryToken, nameToken))) {
                    matchedTokens++;
                }
            }
            if (matchedTokens > bestMatches) {
                bestMatches = matchedTokens;
                matches.clear();
            }
            if (matchedTokens > 0 && matchedTokens == bestMatches) matches.add(product);
        }
        return bestMatches * 2 >= queryTokens.size() ? matches : List.of();
    }

    private boolean tokenMatches(String query, String candidate) {
        if (query.equals(candidate)) return true;
        return query.length() >= 4 && candidate.length() >= 4 && editDistanceAtMostOne(query, candidate);
    }

    private boolean editDistanceAtMostOne(String left, String right) {
        if (Math.abs(left.length() - right.length()) > 1) return false;
        int i = 0, j = 0, differences = 0;
        while (i < left.length() && j < right.length()) {
            if (left.charAt(i) == right.charAt(j)) {
                i++;
                j++;
            } else {
                if (++differences > 1) return false;
                if (left.length() > right.length()) i++;
                else if (right.length() > left.length()) j++;
                else { i++; j++; }
            }
        }
        return differences + (i < left.length() || j < right.length() ? 1 : 0) <= 1;
    }

    private boolean containsAny(String question, String... phrases) {
        String padded = " " + question + " ";
        for (String phrase : phrases) {
            String normalizedPhrase = normalize(phrase);
            if (padded.contains(" " + normalizedPhrase + " ")) return true;
        }
        return false;
    }

    private String normalize(String text) {
        return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", " ")
            .trim()
            .replaceAll("\\s+", " ");
    }

    private String money(double value) {
        java.text.NumberFormat format = java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"));
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return "₹" + format.format(value);
    }
}
