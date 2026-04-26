package com.ticketmaster.model.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReserveSeatsRequest {
    
    @NotNull(message = "showId is required")
    private Long showId;
    
    @NotEmpty(message = "User ID mapping is required")
    private String userId;
    
    @NotEmpty(message = "At least one seat must be selected")
    private List<Long> showSeatIds;
}
