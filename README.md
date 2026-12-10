# Smart Inventory Demand Predictor

A Java web application for managing inventory, tracking demand, serving customer orders, and planning replenishment. The demand predictor is rule-based: it estimates daily demand from recent sales and combines it with product lead time and a safety buffer; it does not use machine learning.

## Features

- Product catalog with search, category filtering, sorting, editing, stock adjustments, validation, and deletion safeguards.
- Dynamic dashboard with stock quantity/value, sales, revenue, low-stock counts, order counts, category mix, and seller rankings.
- Demand-based restock suggestions and a FIFO pending restock-request queue.
- Supplier management for administrator accounts.
- Customer registration, shopping cart, transactional checkout, order history, and order status management.
- Stock validation and decrement, order item snapshots, sales history updates, and inventory restoration when an eligible order is cancelled.
- PDF receipt generation after a successful order commit, unique invoice numbers, and receipt downloads.
- CSV downloads for inventory, sales, orders, and suppliers. Generated reports are also written under `reports/`.
- Customer feedback and contact forms, with administrator review and feedback deletion.
- Role-aware access: new signups are customers; existing accounts migrate as staff; administrators can provision staff accounts.
- Passwords use salted PBKDF2 hashes; session tokens are hashed in the database.
- Responsive home/about content and a four-column footer matching the existing visual theme.

## Technologies

- Java 25, Maven, JDK `HttpServer`
- JDBC and embedded H2 database
- Gson for JSON
- Apache PDFBox for PDF receipts
- HTML, CSS, and vanilla JavaScript

## Java concepts used

Packages and classes, encapsulation, inheritance and polymorphism (`Product` subclasses), factory abstraction, records, interfaces provided by JDBC, `ArrayList`, `HashMap`, `Queue`, `Comparator`, prepared statements, JDBC transactions, custom exceptions, Java Date/Time API, password hashing, and file handling for PDF/CSV reports.

## Database structure

The schema is created and migrated idempotently by `Database.init()` at application startup. The H2 database is stored at `./data/inventory`.

| Table | Purpose |
|---|---|
| `products` | Product catalog and on-hand stock |
| `sales` | Sales activity, including sales linked to customer orders |
| `users` | Email, password hash, and account role |
| `sessions` | Hashed login sessions and expiration |
| `suppliers` | Supplier contact and product details |
| `orders` | Customer, total, status, and timestamp for each order |
| `order_items` | Product-name/price snapshots and quantities per order |
| `invoices` | Unique invoice number and generated PDF path |
| `customer_feedback` | Customer rating and feedback message |
| `contact_messages` | Submitted contact form messages |
| `catalog_migrations` | Existing one-time demo catalog migration marker |

Order creation locks the requested stock rows and commits the order, order items, stock reductions, and sales entries in one transaction. Cancelling an eligible order restores inventory in a transaction. Completed and already-cancelled orders cannot be cancelled/reopened.

## Installation and run

1. Install JDK 25 and Maven.
2. From this directory, build and run:

   ```text
   mvn clean package
   java -jar target/smart-inventory-1.0.jar
   ```

   For development, `mvn compile exec:java` is also available.
3. Open `http://localhost:8080`.

Set `PORT` to change the listening port. On first startup, configure `ADMIN_EMAIL` and `ADMIN_PASSWORD` to create the initial administrator. Both variables are required together; the password is hashed before it is stored. If not configured, registered accounts have customer access and the first admin must be bootstrapped later. Do not put credentials in frontend files or commit them.

Existing user rows are migrated to the `STAFF` role. New self-service registrations receive the `CUSTOMER` role. Administrators can create staff logins from the Team page.

Contact information in the footer accepts `PROJECT_EMAIL`, `PROJECT_PHONE`, `PROJECT_ADDRESS`, and `PROJECT_HOURS`. The defaults are clearly marked demo details. Social profile links are intentionally not configured; no project accounts are fabricated.

## Workflow

1. Sign in as an administrator and add inventory and supplier records.
2. Staff can record sales, adjust stock, and review dashboard and restock suggestions.
3. Customers register, browse available products, add quantities to a cart, and place an order.
4. Checkout validates live stock and persists the order and item snapshots transactionally; a PDF receipt and invoice record are generated after commit.
5. Customers view order history and download receipts. Administrators search/filter orders and update status.
6. Administrators review feedback and contact messages and download CSV reports.

## Screenshots

No screenshots are currently included in this repository. Add current application screenshots here after launching with representative demo data.

## API overview

- Authentication: `/api/auth/signup`, `/api/auth/login`, `/api/auth/me`, `/api/auth/logout`
- Products, stock, sales, suggestions, restock requests, and dashboard: `/api/products`, `/api/sales`, `/api/suggestions`, `/api/requests`, `/api/report`
- Orders and receipts: `/api/orders`, `/api/orders/{orderId}`, `/api/orders/{orderId}/status`, `/api/orders/{orderId}/receipt`
- Suppliers and CSV reports: `/api/suppliers`, `/api/reports/{inventory|sales|orders|suppliers}`
- Feedback and contacts: `/api/feedback`, `/api/feedback/featured`, `/api/contact`

The application is intended for local coursework evaluation. Configure HTTPS, privacy terms, contact details, account lifecycle controls, and payment processing before exposing it as a production store. Checkout currently records an unpaid order; it does not process payments.
