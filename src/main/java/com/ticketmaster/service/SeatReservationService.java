package com.ticketmaster.service;

import com.ticketmaster.exception.ConcurrentBookingException;
import com.ticketmaster.exception.SeatAlreadyBookedException;
import com.ticketmaster.model.entity.ShowSeat;
import com.ticketmaster.model.enums.SeatStatus;
import com.ticketmaster.repository.ShowSeatRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Redis-backed seat state + reservation operations.
 *
 * Redis contract:
 * - Hash: show:{showId}:seats => AVAILABLE/BOOKED (durable availability view)
 * - Lock key: lock:show:{showId}:seat:{showSeatId} exists => seat reserved (temporary)
 *
 * All lock acquisition and booking finalization is done using Lua scripts to ensure atomicity.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SeatReservationService {

    private static final String REDIS_AVAILABLE = "AVAILABLE";
    private static final String REDIS_BOOKED = "BOOKED";

    private final ShowSeatRepository showSeatRepository;
    private final StringRedisTemplate stringRedisTemplate;

    @Qualifier("checkAndLockManyScript")
    private final DefaultRedisScript<String> checkAndLockManyScript;
    @Qualifier("unlockManyScript")
    private final DefaultRedisScript<String> unlockManyScript;
    @Qualifier("finalizeBookingScript")
    private final DefaultRedisScript<String> finalizeBookingScript;

    public void ensureSeatsHashWarmed(Long showId) {
        final String hashKey = seatsHashKey(showId);
        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(hashKey))) {
            return;
        }

        log.info("Warming seats hash in Redis for showId: {}", showId);
        final List<ShowSeat> showSeats = showSeatRepository.findByShowIdWithSeat(showId);
        if (showSeats.isEmpty()) {
            throw new IllegalArgumentException("No seats found for showId: " + showId);
        }

        final Map<String, String> seatStatusById = new HashMap<>(showSeats.size());
        for (ShowSeat ss : showSeats) {
            seatStatusById.put(String.valueOf(ss.getId()),
                    ss.getStatus() == SeatStatus.BOOKED ? REDIS_BOOKED : REDIS_AVAILABLE);
        }
        stringRedisTemplate.opsForHash().putAll(hashKey, seatStatusById);
    }

    /**
     * Resolve effective seat status for a show by combining:
     * - Hash status (AVAILABLE/BOOKED)
     * - Lock-key presence (=> LOCKED if hash says AVAILABLE)
     */
    public Map<Long, SeatStatus> resolveSeatStatuses(Long showId, List<Long> showSeatIds, boolean strictHash) {
        ensureSeatsHashWarmed(showId);

        final List<String> seatIdStrings = showSeatIds.stream().map(String::valueOf).toList();
        final List<Object> hashStatuses = stringRedisTemplate.opsForHash()
                .multiGet(seatsHashKey(showId), new ArrayList<>(seatIdStrings));

        final Map<Long, SeatStatus> statusBySeatId = new HashMap<>(showSeatIds.size());
        for (int i = 0; i < showSeatIds.size(); i++) {
            final Long seatId = showSeatIds.get(i);
            final Object raw = (hashStatuses != null && i < hashStatuses.size()) ? hashStatuses.get(i) : null;
            final String statusStr = raw == null ? null : raw.toString();

            if (REDIS_BOOKED.equals(statusStr)) {
                statusBySeatId.put(seatId, SeatStatus.BOOKED);
            } else if (REDIS_AVAILABLE.equals(statusStr)) {
                statusBySeatId.put(seatId, SeatStatus.AVAILABLE);
            } else if (strictHash) {
                throw new IllegalArgumentException("Seat status missing from cache for showSeatId: " + seatId);
            } else {
                statusBySeatId.put(seatId, SeatStatus.AVAILABLE);
            }
        }

        final List<String> lockKeys = showSeatIds.stream().map(id -> seatLockKey(showId, id)).toList();
        final List<String> lockValues = stringRedisTemplate.opsForValue().multiGet(lockKeys);
        if (lockValues != null) {
            for (int i = 0; i < showSeatIds.size(); i++) {
                final Long seatId = showSeatIds.get(i);
                if (statusBySeatId.get(seatId) == SeatStatus.AVAILABLE && lockValues.get(i) != null) {
                    statusBySeatId.put(seatId, SeatStatus.LOCKED);
                }
            }
        }

        return statusBySeatId;
    }

    public void reserveSeatsOrThrow(Long showId, List<Long> showSeatIds, String bookingReference, long ttlSeconds) {
        ensureSeatsHashWarmed(showId);
        final String result = runRedisLockMany(showId, showSeatIds, bookingReference, ttlSeconds);
        if (!"OK".equals(result)) {
            throw mapRedisReservationError(result);
        }
    }

    /**
     * Finalize booking atomically:
     * - verifies all lock keys exist and match bookingReference
     * - deletes lock keys
     * - marks seats BOOKED in show seats hash
     */
    public boolean finalizeBooking(Long showId, List<Long> showSeatIds, String bookingReference) {
        ensureSeatsHashWarmed(showId);
        final String result = runRedisFinalizeBooking(showId, showSeatIds, bookingReference);
        return "OK".equals(result);
    }

    /**
     * Best-effort unlock of seats for a booking (guarded by bookingReference).
     */
    public void unlockSeats(Long showId, List<Long> showSeatIds, String bookingReference) {
        List<String> keys = new ArrayList<>(showSeatIds.size() + 1);
        keys.add(seatsHashKey(showId));
        for (Long id : showSeatIds) {
            keys.add(seatLockKey(showId, id));
        }

        List<String> args = new ArrayList<>(showSeatIds.size() + 1);
        args.add(bookingReference);
        for (Long id : showSeatIds) {
            args.add(String.valueOf(id));
        }

        stringRedisTemplate.execute(unlockManyScript, keys, args.toArray());
    }

    private String runRedisLockMany(Long showId, List<Long> seatIds, String bookingReference, long ttlSeconds) {
        List<String> keys = new ArrayList<>(seatIds.size() + 1);
        keys.add(seatsHashKey(showId));
        for (Long id : seatIds) {
            keys.add(seatLockKey(showId, id));
        }

        List<String> args = new ArrayList<>(seatIds.size() + 2);
        args.add(bookingReference);
        args.add(String.valueOf(ttlSeconds));
        for (Long id : seatIds) {
            args.add(String.valueOf(id));
        }

        return stringRedisTemplate.execute(checkAndLockManyScript, keys, args.toArray());
    }

    private String runRedisFinalizeBooking(Long showId, List<Long> seatIds, String bookingReference) {
        List<String> keys = new ArrayList<>(seatIds.size() + 1);
        keys.add(seatsHashKey(showId));
        for (Long id : seatIds) {
            keys.add(seatLockKey(showId, id));
        }

        List<String> args = new ArrayList<>(seatIds.size() + 1);
        args.add(bookingReference);
        for (Long id : seatIds) {
            args.add(String.valueOf(id));
        }

        return stringRedisTemplate.execute(finalizeBookingScript, keys, args.toArray());
    }

    private RuntimeException mapRedisReservationError(String scriptResult) {
        // Expected: ERR:<REASON>:<seatId>
        if (scriptResult == null || scriptResult.isBlank()) {
            return new ConcurrentBookingException("Seat reservation failed");
        }
        if (!scriptResult.startsWith("ERR:")) {
            return new ConcurrentBookingException("Seat reservation failed: " + scriptResult);
        }

        String[] parts = scriptResult.split(":", 3);
        String reason = (parts.length >= 2) ? parts[1] : "LOCKED";
        String seatId = (parts.length == 3) ? parts[2] : "";

        return switch (reason) {
            case "BOOKED" -> new SeatAlreadyBookedException("Seat already booked: " + seatId);
            case "INVALID" -> new IllegalArgumentException("Invalid seatId in cache: " + seatId);
            default -> new ConcurrentBookingException("Seat currently reserved: " + seatId);
        };
    }

    private String seatsHashKey(Long showId) {
        return "show:" + showId + ":seats";
    }

    private String seatLockKey(Long showId, Long showSeatId) {
        return "lock:show:" + showId + ":seat:" + showSeatId;
    }
}

