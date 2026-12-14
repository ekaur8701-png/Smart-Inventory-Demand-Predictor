package com.inventory.service;

import com.inventory.db.OrderDao;
import com.inventory.exception.AuthenticationException;
import com.inventory.exception.InventoryException;
import com.inventory.model.CustomerOrder;
import com.inventory.model.OrderLine;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.font.PDType1Font;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class OrderService {
    private final OrderDao dao = new OrderDao();

    public CustomerOrder place(String name, String email, Map<Integer, Integer> items) {
        validateCustomer(name, email);
        CustomerOrder order = dao.create(name.trim(), email, items);
        ensureReceipt(order.orderNumber());
        return dao.findByNumber(order.orderNumber());
    }

    public CustomerOrder place(String name, String email, Map<Integer, Integer> items, String addressLine,
                               String city, String state, String postalCode, String phone,
                               String shippingMethod, String paymentMethod) {
        validateCustomer(name, email);
        if (addressLine == null || addressLine.isBlank() || city == null || city.isBlank()
                || state == null || state.isBlank() || postalCode == null || postalCode.isBlank()) {
            throw new InventoryException("Enter a complete shipping address");
        }
        String address = String.join(", ", List.of(addressLine, city, state, postalCode).stream()
            .map(value -> value == null ? "" : value.trim()).toList());
        if (address.length() > 1000) {
            throw new InventoryException("Enter a complete shipping address");
        }
        if (phone == null || phone.isBlank() || phone.length() > 40) {
            throw new InventoryException("Enter a valid shipping phone number");
        }
        if (shippingMethod == null || !List.of("STANDARD", "EXPRESS").contains(shippingMethod)) {
            throw new InventoryException("Choose a valid shipping method");
        }
        if (paymentMethod == null || !List.of("CASH_ON_DELIVERY", "ONLINE_DEMO").contains(paymentMethod)) {
            throw new InventoryException("Choose a valid payment method");
        }
        CustomerOrder order = dao.create(name.trim(), email, items, address, phone.trim(),
            shippingMethod, paymentMethod);
        ensureReceipt(order.orderNumber());
        return dao.findByNumber(order.orderNumber());
    }

    public List<CustomerOrder> list(AuthService.User user, String orderId, String fromDate, String toDate, String status) {
        if ("CUSTOMER".equals(user.role())) return dao.findForCustomer(user.email());
        if (!"ADMIN".equals(user.role())) throw new AuthenticationException(403, "Administrator access is required to view all orders");
        return dao.findAll(orderId, fromDate, toDate, status);
    }

    public CustomerOrder get(AuthService.User user, String orderNumber) {
        CustomerOrder order = dao.findByNumber(orderNumber);
        requireOwnerOrStaff(user, order);
        return order;
    }

    public CustomerOrder updateStatus(AuthService.User user, String orderNumber, String status) {
        if ("CUSTOMER".equals(user.role())) {
            throw new AuthenticationException(403, "Staff access is required to update order status");
        }
        dao.updateStatus(orderNumber, status);
        return dao.findByNumber(orderNumber);
    }

    public ReceiptDownload receipt(AuthService.User user, String orderNumber) {
        CustomerOrder order = dao.findByNumber(orderNumber);
        requireOwnerOrStaff(user, order);
        OrderDao.Invoice invoice = ensureReceipt(orderNumber);
        try {
            return new ReceiptDownload(invoice.invoiceNumber() + ".pdf", Files.readAllBytes(Path.of(invoice.path())));
        } catch (IOException e) {
            throw new InventoryException("Could not read the generated receipt", e);
        }
    }

    private OrderDao.Invoice ensureReceipt(String orderNumber) {
        CustomerOrder order = dao.findByNumber(orderNumber);
        if (order.invoiceNumber() != null) return dao.invoice(orderNumber);
        String invoiceNumber = "INV-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        Path output = Path.of("invoices", invoiceNumber + ".pdf");
        try {
            Files.createDirectories(output.getParent());
            try (PDDocument document = new PDDocument()) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 18);
                    content.newLineAtOffset(52, 740);
                    line(content, "Smart Inventory Store");
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                    line(content, "INVOICE: " + invoiceNumber);
                    line(content, "Order ID: " + order.orderNumber());
                    line(content, "Order date: " + order.createdAt());
                    line(content, "Customer: " + order.customerName());
                    line(content, "Email: " + order.customerEmail());
                    line(content, "Ship to: " + order.shippingAddress());
                    line(content, "Shipping phone: " + order.shippingPhone());
                    line(content, "Shipping method: " + order.shippingMethod());
                    content.newLineAtOffset(0, -22);
                    line(content, "Product                         Qty       Unit price       Subtotal");
                    for (OrderLine item : order.items()) {
                        line(content, fit(item.productName(), 29) + "  " + item.quantity() + "       " +
                            String.format("INR %.2f", item.unitPrice()) + "       " +
                            String.format("INR %.2f", item.subtotal()));
                    }
                    content.newLineAtOffset(0, -18);
                    line(content, String.format("Total amount: INR %.2f", order.total()));
                    line(content, "Payment method: " + order.paymentMethod());
                    line(content, "Payment status: Unpaid");
                    content.newLineAtOffset(0, -26);
                    line(content, "Thank you for shopping with Smart Inventory Store!");
                    content.endText();
                }
                document.save(output.toFile());
            }
            return dao.saveInvoice(orderNumber, invoiceNumber, output.toString());
        } catch (IOException e) {
            throw new InventoryException("Order was placed, but receipt generation failed", e);
        }
    }

    private void line(PDPageContentStream content, String value) throws IOException {
        content.showText(ascii(value));
        content.newLineAtOffset(0, -17);
    }

    private String ascii(String value) {
        return value.replaceAll("[^\\x20-\\x7E]", "?");
    }

    private String fit(String value, int width) {
        return value.length() <= width ? value : value.substring(0, width - 3) + "...";
    }

    private void validateCustomer(String name, String email) {
        if (name == null || name.isBlank()) throw new InventoryException("Customer name is required");
        if (email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
            throw new InventoryException("Enter a valid customer email address");
        }
    }

    private void requireOwnerOrStaff(AuthService.User user, CustomerOrder order) {
        if ("CUSTOMER".equals(user.role()) && !order.customerEmail().equalsIgnoreCase(user.email())) {
            throw new AuthenticationException(403, "You cannot access another customer's order");
        }
    }

    public record ReceiptDownload(String filename, byte[] content) {}
}
