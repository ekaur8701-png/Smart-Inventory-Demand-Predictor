# Smart Inventory Demand Predictor

A Java 21 web application for managing a physical shop's inventory, sales, suppliers, replenishment, staff access, and demand. Forecasting uses recorded sales with a weighted moving average; it does not use machine learning.

## Features

- Product catalog with search, category filtering, sorting, selling/purchase prices, validation, and deletion safeguards that preserve transaction history.
- Database-backed owner dashboard with inventory totals, current-day/month/all-time sales, low/out-of-stock counts, pending restocks, and recent activity.
- Persistent restock records linked to suppliers, including purchase costs and pending/received states; inventory changes only on receipt.
- Supplier management for administrator accounts.
- Legacy customer, order, invoice, and feedback tables are retained; customer sign-up, login, shopping, checkout, and customer order views are disabled.
- Staff/admin sales lock stock and commit inventory deduction plus sales history together; overselling is rejected.
- CSV downloads for inventory, sales, orders, and suppliers. Generated reports are also written under `reports/`.
- Product-level 7-day and 30-day demand forecasts using a weighted moving average over recorded daily sales.
- Persistent low, critical, and out-of-stock notifications with an unread count and restock shortcut.
- Administrator review of retained feedback and messages.
- An internal rule-based assistant for live product, low-stock, sales, revenue, and restock questions.
- Internal-only role access; administrators can create, edit, activate/deactivate, reset, and delete staff accounts.
- Unique staff usernames, profile and password self-service, account session revocation, and administrator-visible login and activity history.
- Staff can view/search inventory, permitted sales, and stock alerts, and record sales. Product changes, suppliers, restocks, forecasts, full reports, business settings, and staff management are administrator-only.
- Passwords use salted PBKDF2 hashes; session tokens are hashed in the database.
- Responsive internal management interface matching the existing visual theme.

## Technologies

- Java 21, Maven, JDK `HttpServer`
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
| `restocks` | Supplier-linked quantities, dates, costs, and receipt status |
| `users` | Email, unique username, display name, password hash, role, and active status |
| `sessions` | Hashed login sessions and expiration |
| `account_activity` | Staff login attempts and account activity history; retained after account deletion |
| `suppliers` | Supplier contact and product details |
| `orders`, `order_items`, `invoices` | Preserved legacy customer-order history; customer checkout is disabled |
| `customer_feedback`, `contact_messages` | Preserved legacy feedback/messages; administrator review remains available |
| `business_settings` | Administrator-managed shop details |
| `catalog_migrations` | Legacy migration marker; startup no longer replaces inventory or sales |

Sale recording and restock receipt use database transactions. A pending restock does not affect on-hand quantity; receipt locks the transaction and can be applied only once. Product deletion is blocked when historical sales, orders, or restocks reference the product.

## Installation and run

1. Install JDK 21 and Maven.
2. From this directory, build and run:

   ```text
   mvn clean package
   java -jar target/smart-inventory-1.0.jar
   ```

   For development, `mvn compile exec:java` is also available.
3. Open `http://localhost:8080`.

Set `PORT` to change the listening port. Configure `ADMIN_EMAIL` and `ADMIN_PASSWORD` together to provision the initial administrator; passwords are hashed before storage. Do not put credentials in frontend files or commit them.

Existing account records and roles are preserved. Customer-role accounts remain stored but cannot authenticate to the internal application. Administrators create staff logins from the Team page.

Staff log in with their unique username or email address. Administrators manage staff on the Team page; changing a staff password or deactivating an account revokes that account's active sessions. Staff can review their own profile and change their password from My account. Account roles are set only by server-side provisioning and cannot be changed through staff self-service.

Shop contact information and business settings are maintained by an administrator in Business Settings.

## Workflow

1. Sign in as an administrator and maintain inventory, suppliers, staff, and business settings.
2. Staff search stock and record in-person sales.
3. Administrators save pending restocks with supplier, date, quantity, and unit purchase cost.
4. Confirm receipt when stock physically arrives; only then does the application increase inventory.
5. Review sales, alerts, reports, historical order records, and database-backed demand forecasts.

## Demand forecasting and stock alerts

The dashboard forecast uses the existing sales table and excludes sales attached to cancelled orders. It buckets the last 30 calendar days by product, including days with no recorded sales, then applies increasing weights to more recent days. Forecast totals are rounded up to whole units. At least seven distinct sale days in that 30-day window are required; otherwise the dashboard shows historical/current totals but does not invent a forecast or stock recommendation. Forecasts are estimates, not guaranteed sales. Recommended stock is the 30-day forecast plus the product's existing `reorder_level`.

The existing `products.reorder_level` column is the minimum-stock threshold, so no additional product column is needed. Zero quantity is **Out of Stock**; positive quantity at or below half the threshold (rounded up) is **Critical Stock**; remaining quantities at or below the threshold are **Low Stock**. A single persistent notification row per product tracks the current unresolved stock issue. Quantity/status changes update that row and make it unread; resolving an alert deactivates it, and a later issue reuses the same row. The alert list is reconciled against current stock on dashboard/alert reads and refreshed while staff are signed in.

Staff and administrators can use these authenticated endpoints:

```text
GET  /api/forecast?productId={id}
GET  /api/notifications
POST /api/notifications/{id}/read
```

Run the focused forecasting and stock-alert tests with:

```text
mvn -Dtest=ForecastServiceTest,StockAlertServiceTest test
```

## Smart Assistant

The floating internal assistant is available to authenticated shop staff and administrators. It uses Java keyword/phrase rules, normalization, and one-character product-token typo matching; it does not call an external AI service.

`ChatbotService` reads products through `ProductDao`, restock/demand estimates through `InventoryService`, and sales through `SaleDao`. It uses current database records, does not alter business data, and never includes customer details.

Messages are limited to 500 characters, request bodies are size-limited, and user text is never interpreted as SQL or inserted into HTML. The API endpoint is:

```text
POST /api/chatbot/message
Content-Type: application/json
{"message":"Which products should I restock?"}
```

Run the focused chatbot tests and the application from this directory:

```text
mvn test
mvn compile exec:java
```

To try the API from PowerShell, sign in with an existing account (replace the placeholders) and reuse its session cookie:

```powershell
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$credentials = @{ email = "YOUR_EMAIL"; password = "YOUR_PASSWORD" } | ConvertTo-Json
Invoke-RestMethod -Uri http://localhost:8080/api/auth/login -Method Post -WebSession $session -ContentType 'application/json' -Body $credentials
$question = @{ message = "Which products are running low?" } | ConvertTo-Json
Invoke-RestMethod -Uri http://localhost:8080/api/chatbot/message -Method Post -WebSession $session -ContentType 'application/json' -Body $question
```

## Screenshots

No screenshots are currently included in this repository.

## API overview

- Authentication/profile: `/api/auth/login`, `/api/auth/me`, `/api/auth/password`, `/api/auth/logout`
- Administrator staff management: `/api/admin/staff` (list/create), `/api/admin/staff/{id}` (edit/delete), `/api/admin/staff/{id}/status`, `/api/admin/staff/{id}/password`, `/api/admin/staff/{id}/history?type=login|activity`
- Products, sales, suggestions, and role-limited dashboard: `/api/products`, `/api/sales`, `/api/suggestions`, `/api/dashboard`
- Restocks and supplier purchase history: `/api/restocks`, `/api/restocks/{id}/receive`, `/api/suppliers/{id}/restocks`
- Administrator-only suppliers, business settings, historical orders, and reports: `/api/suppliers`, `/api/settings`, `/api/orders`, `/api/reports/{inventory|sales|orders|suppliers}`
- Administrator-only retained feedback and messages: `/api/feedback`, `/api/contact`
- Rule-based chatbot: `POST /api/chatbot/message`

The customer storefront and checkout are disabled. Existing order, invoice, customer, and feedback records remain in H2 for historical reference; startup does not seed or replace inventory/sales data.
