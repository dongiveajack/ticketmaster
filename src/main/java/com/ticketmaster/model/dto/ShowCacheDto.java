package com.ticketmaster.model.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Lightweight show metadata stored in Redis to avoid DB hits on hot show booking paths.
 */
@Data
@Builder
public class ShowCacheDto {
    private Long showId;
    private LocalDateTime endTime;
    private BigDecimal priceRegular;
    private BigDecimal pricePremium;
    private BigDecimal priceVip;
}
