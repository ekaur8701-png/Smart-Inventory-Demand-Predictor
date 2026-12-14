package com.inventory.db;

import com.inventory.exception.InventoryException;
import com.inventory.exception.OutOfStockException;
import com.inventory.model.CustomerOrder;
import com.inventory.model.OrderLine;
import com.inventory.model.Product;

import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class OrderDao {
    public CustomerOrder create(String customerName, String customerEmail, Map<Integer, Integer> quantities) {
        return create(customerName, customerEmail, quantities, "", "", "STANDARD", "CASH_ON_DELIVERY");
    }

    public CustomerOrder create(String customerName, String customerEmail, Map<Integer, Integer> quantities,
                                String shippingAddress, String shippingPhone, String shippingMethod,
                                String paymentMethod) {
        if (quantities == null || quantities.isEmpty()) throw new InventoryException("Your cart is empty");
        String orderNumber = "ORD-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                List<OrderLine> items = new ArrayList<>();
                double total = 0;
                for (Map.Entry<Integer, Integer> entry : quantities.entrySet()) {
                    int productId = entry.getKey();
                    int quantity = entry.getValue();
                    if (productId <= 0 || quantity <= 0) throw new InventoryException("Invalid product or quantity in cart");
                    Product product;
                    try (PreparedStatement ps = c.prepareStatement("SELECT id,name,price,quantity FROM products WHERE id=? FOR UPDATE")) {
                        ps.setInt(1, productId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) throw new InventoryException("Product not found: " + productId);
                            product = new Product(rs.getInt("id"), rs.getString("name"), "", "GENERAL",
                                rs.getDouble("price"), rs.getInt("quantity"), 0);
                        }
                    }
                    if (quantity > product.getQuantity()) {
                        throw new OutOfStockException(product.getName(), product.getQuantity(), quantity);
                    }
                    double subtotal = product.getPrice() * quantity;
                    items.add(new OrderLine(productId, product.getName(), quantity, product.getPrice(), subtotal));
                    total += subtotal;
                }

                int orderId;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO orders(order_number,customer_name,customer_email,status,total,created_at," +
                        "shipping_address,shipping_phone,shipping_method,payment_method) " +
                        "VALUES(?,?,?,'Pending',?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, orderNumber); ps.setString(2, customerName); ps.setString(3, customerEmail);
                    ps.setDouble(4, total); ps.setTimestamp(5, Timestamp.valueOf(LocalDateTime.now()));
                    ps.setString(6, shippingAddress); ps.setString(7, shippingPhone);
                    ps.setString(8, shippingMethod); ps.setString(9, paymentMethod);
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        if (!keys.next()) throw new InventoryException("Could not retrieve order ID");
                        orderId = keys.getInt(1);
                    }
                }

                for (OrderLine item : items) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO order_items(order_id,product_id,product_name,quantity,unit_price,subtotal) VALUES(?,?,?,?,?,?)")) {
                        ps.setInt(1, orderId); ps.setInt(2, item.productId()); ps.setString(3, item.productName());
                        ps.setInt(4, item.quantity()); ps.setDouble(5, item.unitPrice()); ps.setDouble(6, item.subtotal());
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = c.prepareStatement("UPDATE products SET quantity=quantity-? WHERE id=? AND quantity>=?")) {
                        ps.setInt(1, item.quantity()); ps.setInt(2, item.productId()); ps.setInt(3, item.quantity());
                        if (ps.executeUpdate() != 1) throw new InventoryException("Stock changed while placing your order; please retry");
                    }
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO sales(product_id,quantity,total,sale_date,order_id) VALUES(?,?,?,?,?)")) {
                        ps.setInt(1, item.productId()); ps.setInt(2, item.quantity()); ps.setDouble(3, item.subtotal());
                        ps.setDate(4, Date.valueOf(LocalDate.now())); ps.setInt(5, orderId); ps.executeUpdate();
                    }
                }
                c.commit();
                return new CustomerOrder(orderNumber, customerName, customerEmail, "Pending", total,
                    LocalDateTime.now().toString(), items, null, shippingAddress, shippingPhone,
                    shippingMethod, paymentMethod);
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Failed to place order", e);
        }
    }

    public List<CustomerOrder> findForCustomer(String email) {
        return find("SELECT * FROM orders WHERE customer_email=? ORDER BY created_at DESC", email);
    }

    public List<CustomerOrder> findAll(String orderNumber, String fromDate, String toDate, String status) {
        StringBuilder sql = new StringBuilder("SELECT * FROM orders WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (orderNumber != null && !orderNumber.isBlank()) {
            sql.append(" AND LOWER(order_number) LIKE ?");
            params.add("%" + orderNumber.trim().toLowerCase() + "%");
        }
        if (fromDate != null && !fromDate.isBlank()) {
            sql.append(" AND created_at>=?");
            params.add(Timestamp.valueOf(LocalDate.parse(fromDate).atStartOfDay()));
        }
        if (toDate != null && !toDate.isBlank()) {
            sql.append(" AND created_at<?");
            params.add(Timestamp.valueOf(LocalDate.parse(toDate).plusDays(1).atStartOfDay()));
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status=?");
            params.add(status);
        }
        sql.append(" ORDER BY created_at DESC");
        return find(sql.toString(), params.toArray());
    }

    public CustomerOrder findByNumber(String orderNumber) {
        List<CustomerOrder> orders = find("SELECT * FROM orders WHERE order_number=?", orderNumber);
        if (orders.isEmpty()) throw new InventoryException("Order not found: " + orderNumber);
        return orders.get(0);
    }

    public void updateStatus(String orderNumber, String status) {
        if (!List.of("Pending", "Confirmed", "Processing", "Completed", "Cancelled").contains(status)) {
            throw new InventoryException("Invalid order status");
        }
        try (Connection c = Database.get()) {
            c.setAutoCommit(false);
            try {
                String current;
                int id;
                try (PreparedStatement ps = c.prepareStatement("SELECT id,status FROM orders WHERE order_number=? FOR UPDATE")) {
                    ps.setString(1, orderNumber);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new InventoryException("Order not found: " + orderNumber);
                        id = rs.getInt("id");
                        current = rs.getString("status");
                    }
                }
                if ("Cancelled".equals(current) && !"Cancelled".equals(status)) {
                    throw new InventoryException("A cancelled order cannot be reopened");
                }
                if ("Completed".equals(current) && "Cancelled".equals(status)) {
                    throw new InventoryException("A completed order cannot be cancelled");
                }
                if ("Cancelled".equals(status) && !"Cancelled".equals(current)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT product_id,quantity FROM order_items WHERE order_id=?")) {
                        ps.setInt(1, id);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                try (PreparedStatement stock = c.prepareStatement(
                                        "UPDATE products SET quantity=quantity+? WHERE id=?")) {
                                    stock.setInt(1, rs.getInt("quantity")); stock.setInt(2, rs.getInt("product_id"));
                                    stock.executeUpdate();
                                }
                            }
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE orders SET status=? WHERE id=?")) {
                    ps.setString(1, status); ps.setInt(2, id); ps.executeUpdate();
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new InventoryException("Could not update order status", e);
        }
    }

    public Invoice saveInvoice(String orderNumber, String invoiceNumber, String path) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO invoices(invoice_number,order_id,file_path,created_at) " +
                 "SELECT ?,id,?,? FROM orders WHERE order_number=?")) {
            ps.setString(1, invoiceNumber); ps.setString(2, path);
            ps.setTimestamp(3, Timestamp.valueOf(LocalDateTime.now())); ps.setString(4, orderNumber);
            if (ps.executeUpdate() != 1) throw new InventoryException("Could not save invoice record");
            return new Invoice(invoiceNumber, path);
        } catch (SQLException e) {
            throw new InventoryException("Could not save invoice record", e);
        }
    }

    public Invoice invoice(String orderNumber) {
        try (Connection c = Database.get();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT i.invoice_number,i.file_path FROM invoices i JOIN orders o ON o.id=i.order_id WHERE o.order_number=?")) {
            ps.setString(1, orderNumber);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new InventoryException("Receipt is not available for order " + orderNumber);
                return new Invoice(rs.getString(1), rs.getString(2));
            }
        } catch (SQLException e) {
            throw new InventoryException("Could not load receipt", e);
        }
    }

    private List<CustomerOrder> find(String sql, Object... params) {
        List<CustomerOrder> orders = new ArrayList<>();
        try (Connection c = Database.get(); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) orders.add(mapOrder(c, rs));
            }
            return orders;
        } catch (SQLException e) {
            throw new InventoryException("Could not load orders", e);
        }
    }

    private CustomerOrder mapOrder(Connection c, ResultSet rs) throws SQLException {
        int id = rs.getInt("id");
        List<OrderLine> items = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM order_items WHERE order_id=? ORDER BY id")) {
            ps.setInt(1, id);
            try (ResultSet lines = ps.executeQuery()) {
                while (lines.next()) items.add(new OrderLine(lines.getInt("product_id"),
                    lines.getString("product_name"), lines.getInt("quantity"), lines.getDouble("unit_price"),
                    lines.getDouble("subtotal")));
            }
        }
        String invoice = null;
        try (PreparedStatement ps = c.prepareStatement("SELECT invoice_number FROM invoices WHERE order_id=?")) {
            ps.setInt(1, id);
            try (ResultSet rsInvoice = ps.executeQuery()) { if (rsInvoice.next()) invoice = rsInvoice.getString(1); }
        }
        return new CustomerOrder(rs.getString("order_number"), rs.getString("customer_name"),
            rs.getString("customer_email"), rs.getString("status"), rs.getDouble("total"),
            rs.getTimestamp("created_at").toString(), items, invoice, rs.getString("shipping_address"),
            rs.getString("shipping_phone"), rs.getString("shipping_method"), rs.getString("payment_method"));
    }

    public record Invoice(String invoiceNumber, String path) {}
}
