# High-Concurrency Ticket Booking System

A robust, distributed ticket booking application built with Spring Boot and Redis, designed to handle high-traffic "Gold Rush" scenarios with atomic consistency and sub-100ms latency.

## 📌 Overview

This project implements a scalable solution for movie ticket booking where thousands of users might compete for the same seats simultaneously. It uses a **Multi-Phase Consistency Model** combining Redis-based distributed locking for speed and Database pessimistic locking for durable consistency.

## 🚀 Key Features

- **Atomic Multi-Seat Reservations**: Reserve multiple seats in a single request.
- **Distributed Locking**: Prevents double-booking at the edge using Redis.
- **Pessimistic State Management**: Ensures DB and Cache never drift, even during payment failures.
- **Lazy Cache Warming**: Automatically populates Redis from DB on the first discovery request.

---

## 📋 Requirements

### Functional Requirements (FR)
- **Seat Discovery**: Users can view the real-time status of seats for a specific show.
- **Multi-Seat Reservation**: Users can select and temporarily lock multiple seats for up to 5-10 minutes.
- **Payment Processing**: Simulated payment flow that confirms or fails a booking.
- **Booking History**: Retrieval of booking details and confirmed status.

### Non-Functional Requirements (NFR)
- **Atomic Consistency**: Guarantee that a single seat can never be booked by two users (Double-Booking protection).
- **Scalability**: Support for high-concurrency bursts during flash sales.
- **High Availability**: Redis-first discovery to minimize direct Database pressure.
- **Performance**: Sub-100ms response times for seat discovery and reservation.

---

## 🏗 System Architecture

### Technology Stack
- **Backend**: Java 17, Spring Boot 3, Spring Data JPA
- **Caching & Locks**: Redis (via Spring Data Redis)
- **Database**: PostgreSQL / MySQL (Hibernate managed)
- **Tooling**: Gradle, Lombok, JUnit 5

### 1. Reservation Flow (Concurrency Protection)
The system uses a **Redis-First Lock** strategy. Before any DB interaction occurs, we acquire a distributed lock.

```mermaid
sequenceDiagram
    participant U as User
    participant C as BookingController
    participant S as BookingService
    participant R as Redis (Locks/Status)
    participant DB as Database

    U->>C: POST /reserve [Seat 101]
    C->>S: reserveSeats()
    S->>R: reserveSeatsOrThrow() (Atomic Lock Acquisition)
    alt Lock Fails
        R-->>S: Collision Error
        S-->>U: 409 Conflict
    else Lock Success
        S->>DB: loadShowSeatsForBooking() (Verify DB Status)
        alt DB Status != AVAILABLE
            S->>R: unlockSeats() (Rollback Lock)
            S-->>U: 500 Inconsistency Error
        else DB OK
            S->>DB: createAndSavePendingBooking()
            S-->>U: 201 Created (Status: PENDING)
        end
    end
```

### 2. Payment Flow (State Finalization)
To prevent "ghost" seats, we acquire a pessimistic DB lock *before* promoting the Redis state from `LOCKED` to `BOOKED`.

```mermaid
sequenceDiagram
    participant U as User
    participant S as BookingService
    participant R as Redis
    participant DB as Database

    U->>S: POST /pay [Booking ID]
    S->>DB: findByIdWithLock() (Pessimistic DB Lock)
    S->>R: finalizeBooking() (Atomic Promote: LOCKED -> BOOKED)
    alt Redis Finalize Success
        S->>DB: Update ShowSeat -> BOOKED
        S->>DB: Update Booking -> CONFIRMED
        S-->>U: 200 OK
    else Redis Finalize Fails (TTL expired)
        S->>DB: Update Booking -> FAILED
        S-->>U: 400 Bad Request
    end
```

---

## 💡 Key Technical Decisions

### 1. The 3-Layer Safety Net
To prevent double-booking, the system employs three layers of protection:
1.  **Redis Locks (TTL-based)**: Provides instant feedback to the user and prevents heavy DB contention during initial seat selection.
2.  **DB Pre-Check**: Before saving a `PENDING` booking, the service verifies the `ShowSeat` status in the DB. This protects against "cache resurrection" (where an old DB state warms up a new cache).
3.  **Pessimistic DB Locks**: During the payment phase, we use `SELECT ... FOR UPDATE` to ensure that seat updates are atomic and globally consistent.

### 2. Operation Ordering for Consistency
In the `processPayment` flow, we reordered the logic to:
- Acquire **Database Lock** first.
- Finalize in **Redis** second.
- Commit **Database Update** last.

**Why?** This ensures that if the database lock is unavailable (due to maintenance or deadlock), we haven't yet committed a permanent "BOOKED" status in Redis, keeping the states synchronized.

### 3. Distributed Failure Handling
If an application node crashes after acquiring a Redis lock but before saving the DB record, the **TTL (Time-to-Live)** on the Redis lock automatically releases the seat after 5 minutes, ensuring no seat is permanently stuck in a "LOCKED" state.

---

## 📡 API Contract

### Seat Discovery
`GET /api/v1/shows/{showId}/seats`
- **Response**: List of seats with labels, types, and current status (`AVAILABLE`, `LOCKED`, `BOOKED`).
- **Behavior**: Lazily populates Redis from DB if the show is not already cached.

### Reservation
`POST /api/v1/bookings/reserve`
- **Request**: `{ "showId": 1, "userId": "u1", "showSeatIds": [101, 102] }`
- **Success (201)**: Returns a `BookingResponse` with `status: PENDING`.
- **Conflict (409/500)**: Returned if any seat is already locked or booked.

### Payment
`POST /api/v1/bookings/{bookingId}/pay`
- **Success (200)**: Finalizes booking, status becomes `CONFIRMED`.
- **Failure**: Booking becomes `FAILED`, seats are released back to `AVAILABLE`.

### Retrieval
`GET /api/v1/bookings/{bookingId}`
- **Response**: Detailed booking status and seat summary.

---

## 🧪 Testing & Validation

The project includes a specialized Python-based **Concurrency Test Suite** to verify the robustness of the distributed locking and multi-user racing scenarios.

### Prerequisites
- Python 3.13+
- `requests` library (`pip install requests`)

### Running the Integrated Collision Test
The script simulates multiple users (2-5) competing for a "Hot Seat" simultaneously.

```bash
python3 test_concurrency.py
```

### What is Validated?
1.  **Atomic Discovery**: Fetches available seats dynamically.
2.  **The Gold Rush**: Synchronizes threads using a `Barrier` to hit the reservation API at the same millisecond.
3.  **Conflict Resolution**: Ensures only **one** user successfully secures the reservation for the overlapping seat.
4.  **End-to-End Lifecycle**: Follows the winning user through the payment flow to verify final DB state.

---

## 🛠 Setup & Installation

1.  **Start Dependencies**: Ensure Redis and your Database are running.
2.  **Configure**: Update `src/main/resources/application.yml` with your connection strings.
3.  **Build**:
    ```bash
    ./gradlew build
    ```
4.  **Run**:
    ```bash
    ./gradlew bootRun
    ```
