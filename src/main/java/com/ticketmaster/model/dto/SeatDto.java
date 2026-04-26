package com.ticketmaster.model.dto;

import com.ticketmaster.model.enums.SeatStatus;
import com.ticketmaster.model.enums.SeatType;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class SeatDto {
    private Long showSeatId;
    private String rowLabel;
    private Integer seatNumber;
    private SeatType seatType;
    private SeatStatus status; // AVAILABLE, LOCKED, BOOKED
}
