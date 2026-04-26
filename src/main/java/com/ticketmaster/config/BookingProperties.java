package com.ticketmaster.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.booking")
public class BookingProperties {
    /**
     * Maximum number of seats that can be reserved in a single request.
     */
    private int maxSeats = 6;

    /**
     * Reservation window for Redis seat locks.
     */
    private long reservationTtlSeconds = 600;
}

