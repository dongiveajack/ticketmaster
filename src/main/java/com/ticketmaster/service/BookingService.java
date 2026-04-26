package com.ticketmaster.service;

import com.ticketmaster.config.BookingProperties;
import com.ticketmaster.model.dto.SeatDto;
import com.ticketmaster.model.dto.BookingResponse;
import com.ticketmaster.model.dto.ReserveSeatsRequest;
import com.ticketmaster.model.dto.ShowSeatsResponse;
import com.ticketmaster.model.entity.Booking;
import com.ticketmaster.model.entity.BookingDetail;
import com.ticketmaster.model.entity.Show;
import com.ticketmaster.model.entity.ShowSeat;
import com.ticketmaster.model.enums.BookingStatus;
import com.ticketmaster.model.enums.SeatStatus;
import com.ticketmaster.model.enums.SeatType;
import com.ticketmaster.repository.BookingRepository;
import com.ticketmaster.repository.ShowRepository;
import com.ticketmaster.repository.ShowSeatRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookingService {

    private final ShowSeatRepository showSeatRepository;
    private final ShowRepository showRepository;
    private final BookingRepository bookingRepository;

    private final BookingProperties bookingProperties;
    private final SeatReservationService seatReservationService;

    /**
     * Fetches seats for a show. 
     * Source of truth:
     * - Seat layout/metadata comes from DB (row/number/type).
     * - Seat availability comes from Redis:
     *   - Hash: show:{showId}:seats => AVAILABLE/BOOKED
     *   - Locks: lock:show:{showId}:seat:{showSeatId} indicates temporary reservation (LOCKED)
     *
     * This method also lazily warms the Redis hash if missing.
     */
    @Transactional(readOnly = true)
    public ShowSeatsResponse getShowSeats(Long showId) {
        if (showId == null) {
            throw new IllegalArgumentException("showId is required");
        }
        final List<ShowSeat> showSeats = showSeatRepository.findByShowIdWithSeat(showId);
        if (showSeats.isEmpty()) {
            throw new IllegalArgumentException("No seats found for showId: " + showId);
        }

        final List<Long> seatIds = showSeats.stream().map(ShowSeat::getId).toList();
        final Map<Long, SeatStatus> statusBySeatId = seatReservationService.resolveSeatStatuses(showId, seatIds, true);

        List<SeatDto> seatDtos = showSeats.stream()
                .map(ss -> SeatDto.builder()
                        .showSeatId(ss.getId())
                        .rowLabel(ss.getSeat().getRowLabel())
                        .seatNumber(ss.getSeat().getSeatNumber())
                        .seatType(ss.getSeat().getSeatType())
                        .status(statusBySeatId.getOrDefault(ss.getId(), SeatStatus.AVAILABLE))
                        .build())
                .collect(Collectors.toList());

        return ShowSeatsResponse.builder().showId(showId).seats(seatDtos).build();
    }

    @Transactional
    public BookingResponse reserveSeats(ReserveSeatsRequest request) {
        final ReserveInput input = validateAndNormalizeReserveInput(request);

        final String bookingReference = UUID.randomUUID().toString();
        seatReservationService.reserveSeatsOrThrow(
                input.showId,
                input.seatIds,
                bookingReference,
                bookingProperties.getReservationTtlSeconds()
        );

        try {
            final Show show = loadShow(input.showId);
            final List<ShowSeat> showSeats = loadShowSeatsForBooking(input.showId, input.seatIds);
            final Booking saved = createAndSavePendingBooking(show, input.userId, bookingReference, showSeats);
            return toBookingResponse(saved, input.showId, showSeats, SeatStatus.LOCKED);
        } catch (RuntimeException e) {
            // Best-effort cleanup: free the Redis locks we just acquired.
            seatReservationService.unlockSeats(input.showId, input.seatIds, bookingReference);
            throw e;
        }
    }

    @Transactional
    public BookingResponse processPayment(Long bookingId) {
        if (bookingId == null) {
            throw new IllegalArgumentException("bookingId is required");
        }

        final Booking booking = bookingRepository.findByIdWithDetails(bookingId)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found: " + bookingId));

        if (booking.getStatus() == BookingStatus.CONFIRMED || booking.getStatus() == BookingStatus.FAILED) {
            return toBookingResponseFromBooking(booking);
        }

        final Long showId = booking.getShow().getId();
        final String bookingReference = booking.getBookingReference();
        final List<Long> seatIds = booking.getBookingDetails().stream()
                .map(bd -> bd.getShowSeat().getId())
                .toList();

        // 1. Simulate payment
        final int roll = ThreadLocalRandom.current().nextInt(1, 101);
        if (roll <= 20) {
            booking.setStatus(BookingStatus.FAILED);
            bookingRepository.save(booking);
            // release locks early so seats become available immediately
            try {
                seatReservationService.unlockSeats(showId, seatIds, bookingReference);
            } catch (RuntimeException ex) {
                log.warn("Failed to unlock seats in Redis for failed payment bookingId={}: {}", bookingId, ex.getMessage());
            }
            return toBookingResponseFromBooking(booking);
        }

        // 2. Acquire DB Lock first (pessimistic)
        final List<ShowSeat> showSeats = showSeatRepository.findByIdInAndShowIdWithLock(seatIds, showId);
        if (showSeats.size() != seatIds.size()) {
            throw new IllegalStateException("Database state inconsistent for booking: " + bookingId);
        }

        // 3. Finalize in Redis (Atomic promote from LOCKED to BOOKED)
        if (!seatReservationService.finalizeBooking(showId, seatIds, bookingReference)) {
            booking.setStatus(BookingStatus.FAILED);
            bookingRepository.save(booking);
            // Best-effort: release any remaining locks for this booking to avoid wasting TTL.
            try {
                seatReservationService.unlockSeats(showId, seatIds, bookingReference);
            } catch (RuntimeException ex) {
                log.warn("Failed to unlock seats in Redis after finalize failure bookingId={}: {}", bookingId, ex.getMessage());
            }
            return toBookingResponseFromBooking(booking);
        }

        // 4. Update DB status
        for (ShowSeat ss : showSeats) {
            ss.setStatus(SeatStatus.BOOKED);
        }
        showSeatRepository.saveAll(showSeats);

        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setConfirmedAt(LocalDateTime.now());
        final Booking saved = bookingRepository.save(booking);
        return toBookingResponseFromBooking(saved);
    }

    public BookingResponse getBooking(Long bookingId) {
        if (bookingId == null) {
            throw new IllegalArgumentException("bookingId is required");
        }
        return bookingRepository.findByIdWithDetails(bookingId)
                .map(this::toBookingResponseFromBooking)
                .orElseThrow(() -> new IllegalArgumentException("Booking not found: " + bookingId));
    }

    private Show loadShow(Long showId) {
        return showRepository.findById(showId)
                .orElseThrow(() -> new IllegalArgumentException("Show not found: " + showId));
    }

    private List<ShowSeat> loadShowSeatsForBooking(Long showId, List<Long> seatIds) {
        List<ShowSeat> showSeats = showSeatRepository.findByIdInAndShowId(seatIds, showId);
        if (showSeats.size() != seatIds.size()) {
            throw new IllegalArgumentException("One or more seats do not belong to showId: " + showId);
        }
        // Verify each seat is actually available in the database
        for (ShowSeat ss : showSeats) {
            if (ss.getStatus() != SeatStatus.AVAILABLE) {
                throw new IllegalStateException("Seat " + ss.getId() + " is no longer available (DB status: " + ss.getStatus() + ")");
            }
        }
        return showSeats;
    }

    private Booking createAndSavePendingBooking(Show show, String userId, String bookingReference, List<ShowSeat> showSeats) {
        Booking booking = new Booking();
        booking.setBookingReference(bookingReference);
        booking.setUserId(userId);
        booking.setShow(show);
        booking.setStatus(BookingStatus.PENDING);

        List<BookingDetail> details = new ArrayList<>(showSeats.size());
        BigDecimal total = BigDecimal.ZERO;
        for (ShowSeat ss : showSeats) {
            BigDecimal price = priceFor(show, ss.getSeat().getSeatType());
            total = total.add(price);
            BookingDetail bd = new BookingDetail();
            bd.setBooking(booking);
            bd.setShowSeat(ss);
            bd.setPrice(price);
            details.add(bd);
        }

        booking.setTotalAmount(total);
        booking.setBookingDetails(details);
        return bookingRepository.save(booking);
    }

    private ReserveInput validateAndNormalizeReserveInput(ReserveSeatsRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("request is required");
        }
        if (request.getShowId() == null) {
            throw new IllegalArgumentException("showId is required");
        }
        if (request.getUserId() == null || request.getUserId().isBlank()) {
            throw new IllegalArgumentException("userId is required");
        }
        if (request.getShowSeatIds() == null || request.getShowSeatIds().isEmpty()) {
            throw new IllegalArgumentException("At least one seat must be selected");
        }

        List<Long> seatIds = request.getShowSeatIds();
        if (seatIds.size() > bookingProperties.getMaxSeats()) {
            throw new IllegalArgumentException("Cannot reserve more than " + bookingProperties.getMaxSeats() + " seats");
        }

        // Preserve request order (nice for clients), but still reject duplicates.
        Set<Long> seen = new HashSet<>();
        for (Long id : seatIds) {
            if (id == null) {
                throw new IllegalArgumentException("seatId cannot be null");
            }
            if (!seen.add(id)) {
                throw new IllegalArgumentException("Duplicate seat ids are not allowed");
            }
        }

        return new ReserveInput(request.getShowId(), request.getUserId().trim(), List.copyOf(seatIds));
    }

    private record ReserveInput(Long showId, String userId, List<Long> seatIds) {}

    private BigDecimal priceFor(Show show, SeatType seatType) {
        return switch (seatType) {
            case REGULAR -> show.getPriceRegular();
            case PREMIUM -> show.getPricePremium();
            case VIP -> show.getPriceVip();
        };
    }

    private BookingResponse toBookingResponse(Booking booking, Long showId, List<ShowSeat> showSeats, SeatStatus seatStatus) {
        List<SeatDto> seatDtos = showSeats.stream()
                .map(ss -> SeatDto.builder()
                        .showSeatId(ss.getId())
                        .rowLabel(ss.getSeat().getRowLabel())
                        .seatNumber(ss.getSeat().getSeatNumber())
                        .seatType(ss.getSeat().getSeatType())
                        .status(seatStatus)
                        .build())
                .collect(Collectors.toList());

        LocalDateTime confirmedAt = booking.getConfirmedAt();
        return BookingResponse.builder()
                .bookingId(booking.getId())
                .bookingReference(booking.getBookingReference())
                .userId(booking.getUserId())
                .showId(showId)
                .totalAmount(booking.getTotalAmount())
                .status(booking.getStatus())
                .createdAt(booking.getCreatedAt())
                .confirmedAt(confirmedAt)
                .seats(seatDtos)
                .build();
    }

    private BookingResponse toBookingResponseFromBooking(Booking booking) {
        final Long showId = booking.getShow().getId();
        final List<ShowSeat> showSeats = booking.getBookingDetails().stream()
                .map(BookingDetail::getShowSeat)
                .toList();

        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            return toBookingResponse(booking, showId, showSeats, SeatStatus.BOOKED);
        }
        if (booking.getStatus() == BookingStatus.PENDING) {
            return toBookingResponse(booking, showId, showSeats, SeatStatus.LOCKED);
        }

        // FAILED/CANCELLED: derive current seat status from Redis to avoid misleading clients.
        // Hash: AVAILABLE/BOOKED, Locks: existence => LOCKED.
        final List<Long> seatIds = showSeats.stream().map(ShowSeat::getId).toList();
        final Map<Long, SeatStatus> bySeatId = seatReservationService.resolveSeatStatuses(showId, seatIds, false);
        List<SeatDto> seatDtos = showSeats.stream()
                .map(ss -> SeatDto.builder()
                        .showSeatId(ss.getId())
                        .rowLabel(ss.getSeat().getRowLabel())
                        .seatNumber(ss.getSeat().getSeatNumber())
                        .seatType(ss.getSeat().getSeatType())
                        .status(bySeatId.getOrDefault(ss.getId(), SeatStatus.AVAILABLE))
                        .build())
                .collect(Collectors.toList());

        return BookingResponse.builder()
                .bookingId(booking.getId())
                .bookingReference(booking.getBookingReference())
                .userId(booking.getUserId())
                .showId(showId)
                .totalAmount(booking.getTotalAmount())
                .status(booking.getStatus())
                .createdAt(booking.getCreatedAt())
                .confirmedAt(booking.getConfirmedAt())
                .seats(seatDtos)
                .build();
    }
}
