package com.inventory.service;

import com.inventory.db.ProductDao;
import com.inventory.db.OrderDao;
import com.inventory.db.SaleDao;
import com.inventory.db.SupplierDao;
import com.inventory.exception.InventoryException;
import com.inventory.model.Product;
import com.inventory.model.Sale;
import com.inventory.model.Supplier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class CsvReportService {
    private final ProductDao productDao = new ProductDao();
    private final SaleDao saleDao = new SaleDao();
    private final SupplierDao supplierDao = new SupplierDao();
    private final OrderDao orderDao = new OrderDao();

    public Download create(String reportType) {
        String header;
        StringBuilder csv = new StringBuilder();
        switch (reportType) {
            case "inventory":
                header = "Product ID,Name,Category,Type,Unit Price,Quantity,Reorder Level,Stock Value\n";
                csv.append(header);
                for (Product p : productDao.findAll()) {
                    row(csv, p.getId(), p.getName(), p.getCategory(), p.getType(), p.getPrice(),
                        p.getQuantity(), p.getReorderLevel(), p.stockValue());
                }
                break;
            case "sales":
                header = "Sale ID,Product ID,Product,Quantity,Total,Date\n";
                csv.append(header);
                for (Sale sale : saleDao.all()) {
                    row(csv, sale.getId(), sale.getProductId(), sale.getProductName(), sale.getQuantity(),
                        sale.getTotal(), sale.getDate());
                }
                break;
            case "suppliers":
                header = "Supplier ID,Name,Email,Phone,Address,Products Supplied\n";
                csv.append(header);
                for (Supplier supplier : supplierDao.findAll("")) {
                    row(csv, supplier.id(), supplier.name(), supplier.email(), supplier.phone(),
                        supplier.address(), supplier.productsSupplied());
                }
                break;
            case "orders":
                csv.append("Order ID,Date,Customer Name,Customer Email,Status,Product,Quantity,Unit Price,Subtotal,Order Total,Invoice Number\n");
                for (var order : orderDao.findAll(null, null, null, null)) {
                    for (var item : order.items()) {
                        row(csv, order.orderNumber(), order.createdAt(), order.customerName(), order.customerEmail(),
                            order.status(), item.productName(), item.quantity(), item.unitPrice(), item.subtotal(),
                            order.total(), order.invoiceNumber());
                    }
                }
                break;
            default:
                throw new InventoryException("Unknown report type: " + reportType);
        }

        String filename = reportType + "-" +
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".csv";
        try {
            Path directory = Path.of("reports");
            Files.createDirectories(directory);
            Path output = directory.resolve(filename);
            Files.writeString(output, csv, StandardCharsets.UTF_8);
            return new Download(filename, Files.readAllBytes(output));
        } catch (IOException e) {
            throw new InventoryException("Could not write CSV report", e);
        }
    }

    private void row(StringBuilder csv, Object... values) {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) csv.append(',');
            String value = String.valueOf(values[i] == null ? "" : values[i]);
            if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) value = "'" + value;
            csv.append('"').append(value.replace("\"", "\"\"")).append('"');
        }
        csv.append('\n');
    }

    public record Download(String filename, byte[] content) {}
}
