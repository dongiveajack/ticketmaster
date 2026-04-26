package com.ticketmaster.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Cached representation of the static seat layout of a show.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShowLayoutDto {
    private Long showId;
    private List<SeatDto> seats;
}
