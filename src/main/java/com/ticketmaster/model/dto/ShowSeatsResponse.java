package com.ticketmaster.model.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ShowSeatsResponse {
    private Long showId;
    private List<SeatDto> seats;
}
