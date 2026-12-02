# Order Service

Order Service manages orders and their items. It saves a snapshot of the buyer from User Service when an order is placed.

## Run locally

Use Java 21, Maven, and Docker. Start User Service with the `GET /api/v1/users/by-email` endpoint available. All services use the same JWT secret.

Copy `.env.example` to `.env` and fill in the password and the shared Base64 JWT secret.

```powershell
docker compose up -d --wait postgres
mvn spring-boot:run
```

When running Order Service with Maven, use a Kafka broker reachable from the host. `KAFKA_BOOTSTRAP_SERVERS` defaults to `localhost:9092`.

To run Order Service in Docker, start the Payment Service Compose stack first so its Kafka broker and `payment-service_default` network are available. Set `USER_SERVICE_URL=http://host.docker.internal:8080` if User Service is available on the host, then run `docker compose up --build -d`. Both services must use the same `CREATE_PAYMENT_TOPIC`, which defaults to `create-payment`.

## API

The service listens on port 8083. Send an access token in the `Authorization: Bearer <token>` header.

| Method | Path |
| --- | --- |
| POST | `/api/v1/orders` |
| GET | `/api/v1/orders/{id}` |
| GET | `/api/v1/orders` |
| GET | `/api/v1/orders/user/{userId}` |
| PATCH | `/api/v1/orders/{id}` |
| DELETE | `/api/v1/orders/{id}` |

To create an order, send the user's email and a list of items.

```json
{"email":"user@example.com","items":[{"itemId":1,"quantity":2}]}
```

Listing supports pagination and the `createdFrom`, `createdTo`, and `statuses` filters. Dates use `YYYY-MM-DD`.

### Update an order

Send `PATCH /api/v1/orders/{id}` with `status`, `items`, or both. Omitted fields keep their current values. An empty body object, an explicit null, an empty item list, or an unknown field returns `400`.

When supplied, `items` is the complete desired list. The service matches repeated product IDs to existing lines by ascending line ID and recalculates the total from catalog prices.

Owners can edit items and cancel their own orders while they are `NEW`. Administrators can edit or cancel a `NEW` order and advance paid orders through `PAID → SHIPPED → DELIVERED`. Access violations return `403`. Status conflicts return `409`. A request with both fields is checked against the order's original status and applied atomically.

Change the quantity in an order that contains a single product:

```json
{"items":[{"itemId":1,"quantity":3}]}
```

Cancel a new order as its owner:

```json
{"status":"CANCELLED"}
```

When an order is created, Order Service fetches the buyer profile from User Service and saves a snapshot. The response's `user` field contains the buyer's details as they were when the order was placed, so later changes to the buyer's name or email do not change the order history. Reads and updates use the saved snapshot without contacting User Service. For orders without a snapshot, the API returns `"user": null`.

### Apply payment results

Order Service consumes `CREATE_PAYMENT` events from Kafka. A successful payment can move an eligible order from `NEW` to `PAID`. A failed payment leaves it `NEW`. Only a successful payment event can mark an order as `PAID`.

Before applying the event, Order Service locks the order and checks its owner, stored total and `paymentRevision`. Editing the order items increments that revision, even if the total stays the same. Duplicate deliveries are safe. Conflicts such as cancellation or an edit after the payment was initiated are sent to the dead-letter topic, `create-payment-dlt` by default.

## Tests

Run `mvn -B verify` with Docker running. Integration tests start PostgreSQL and Kafka with Testcontainers and use WireMock for User Service. GitHub Actions builds and tests the service and uploads the Docker image as a workflow artifact.
