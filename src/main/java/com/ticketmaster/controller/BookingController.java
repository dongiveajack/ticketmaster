package com.ticketmaster.controller;

import com.ticketmaster.model.dto.BookingResponse;
import com.ticketmaster.model.dto.ReserveSeatsRequest;
import com.ticketmaster.model.dto.ShowSeatsResponse;
import com.ticketmaster.service.BookingService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;

    @GetMapping("/shows/{showId}/seats")
    public ResponseEntity<ShowSeatsResponse> getShowSeats(@PathVariable Long showId) {
        return ResponseEntity.ok(bookingService.getShowSeats(showId));
    }

    @PostMapping("/bookings/reserve")
    public ResponseEntity<BookingResponse> reserveSeats(@Valid @RequestBody ReserveSeatsRequest request) {
        BookingResponse response = bookingService.reserveSeats(request);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    @PostMapping("/bookings/{bookingId}/pay")
    public ResponseEntity<BookingResponse> processPayment(@PathVariable Long bookingId) {
        return ResponseEntity.ok(bookingService.processPayment(bookingId));
    }

    @GetMapping("/bookings/{bookingId}")
    public ResponseEntity<BookingResponse> getBooking(@PathVariable Long bookingId) {
        return ResponseEntity.ok(bookingService.getBooking(bookingId));
    }
}
